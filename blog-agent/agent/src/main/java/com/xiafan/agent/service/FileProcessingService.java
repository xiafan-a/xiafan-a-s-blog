package com.xiafan.agent.service;

import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingType;
import com.knuddels.jtokkit.api.IntArrayList;
import com.xiafan.agent.config.AppProperties;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Mirrors fileProcessingService.py (txt/md/pdf/docx extraction + overlapping chunking).
 *
 * <p>Knowledge files are chunked by <b>tokens</b> ({@code app.rag.chunk-tokens}, cl100k_base)
 * instead of characters, so every chunk stays within the embedding model's context budget no
 * matter whether the source is Chinese, English or mixed. Chunks are sentence-aligned when
 * possible and overlap by {@code app.rag.chunk-overlap-tokens} tokens.</p>
 */
@Service
public class FileProcessingService {

    private static final Logger log = LoggerFactory.getLogger(FileProcessingService.class);

    /** cl100k_base is the BPE vocabulary shared by OpenAI-compatible embedding/chat models. */
    private static final Encoding TOKENIZER = Encodings.newDefaultEncodingRegistry()
            .getEncoding(EncodingType.CL100K_BASE);

    private static final String SENTENCE_ENDINGS = "。！？；";
    private static final String LATIN_SENTENCE_ENDINGS = ".!?;";
    private static final String CLOSING_MARKS = "”’\"')]}」』】";

    private final AppProperties props;

    public FileProcessingService(AppProperties props) {
        this.props = props;
    }

    /** Extracts text from file bytes based on its extension (including the dot). */
    public String extractText(byte[] data, String ext) {
        String e = ext == null ? "" : ext.toLowerCase();
        switch (e) {
            case ".txt":
            case ".md":
                return readText(data);
            case ".pdf":
                return readPdf(data);
            case ".docx":
                return readDocx(data);
            default:
                throw new IllegalArgumentException("不支持的文件类型: " + e);
        }
    }

    private String readText(byte[] data) {
        Charset[] encodings = {StandardCharsets.UTF_8, Charset.forName("GBK"), Charset.forName("GB2312"), StandardCharsets.UTF_16};
        for (Charset encoding : encodings) {
            try {
                return new String(data, encoding);
            } catch (Exception ignored) {
                // try next encoding
            }
        }
        throw new IllegalArgumentException("无法解码文件");
    }

    private String readPdf(byte[] data) {
        try (PDDocument doc = Loader.loadPDF(data)) {
            PDFTextStripper stripper = new PDFTextStripper();
            return stripper.getText(doc);
        } catch (IOException e) {
            throw new IllegalArgumentException("PDF解析失败: " + e.getMessage(), e);
        }
    }

    private String readDocx(byte[] data) {
        StringBuilder sb = new StringBuilder();
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(data))) {
            for (XWPFParagraph p : doc.getParagraphs()) {
                String text = p.getText();
                if (text != null && !text.isBlank()) {
                    if (sb.length() > 0) {
                        sb.append("\n");
                    }
                    sb.append(text);
                }
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("DOCX解析失败: " + e.getMessage(), e);
        }
        return sb.toString();
    }

    /**
     * Splits cleaned text into token-bounded, sentence-aligned overlapping chunks. Each chunk
     * carries content/chunk_index/metadata (start_token, end_token, token_count + file metadata).
     */
    public List<Map<String, Object>> chunkText(String text, Map<String, Object> metadata) {
        List<Map<String, Object>> chunks = new ArrayList<>();
        String cleaned = cleanText(text);
        if (cleaned.isEmpty()) {
            return chunks;
        }
        int chunkTokens = Math.max(32, props.getRag().getChunkTokens());
        int overlapTokens = Math.max(0, Math.min(props.getRag().getChunkOverlapTokens(), chunkTokens - 1));

        List<Segment> segments = splitSegments(cleaned, chunkTokens, overlapTokens);
        int[] prefixTokens = new int[segments.size() + 1];
        for (int i = 0; i < segments.size(); i++) {
            prefixTokens[i + 1] = prefixTokens[i] + segments.get(i).tokens();
        }

        int chunkIndex = 0;
        int start = 0;
        while (start < segments.size()) {
            StringBuilder content = new StringBuilder();
            int tokens = 0;
            int end = start;
            while (end < segments.size()) {
                int segmentTokens = segments.get(end).tokens();
                if (end > start && tokens + segmentTokens > chunkTokens) {
                    break;
                }
                if (content.length() > 0) {
                    content.append(' ');
                }
                content.append(segments.get(end).text());
                tokens += segmentTokens;
                end++;
            }
            String chunkContent = content.toString().strip();
            if (!chunkContent.isEmpty()) {
                Map<String, Object> chunkMeta = new LinkedHashMap<>();
                if (metadata != null) {
                    chunkMeta.putAll(metadata);
                }
                chunkMeta.put("start_token", prefixTokens[start]);
                chunkMeta.put("end_token", prefixTokens[end]);
                chunkMeta.put("token_count", tokens);
                Map<String, Object> chunk = new LinkedHashMap<>();
                chunk.put("content", chunkContent);
                chunk.put("chunk_index", chunkIndex++);
                chunk.put("metadata", chunkMeta);
                chunks.add(chunk);
            }
            if (end >= segments.size()) {
                break;
            }
            // Step back over trailing segments until the token overlap budget is used up.
            int next = end;
            int overlap = 0;
            while (next > start + 1 && overlap + segments.get(next - 1).tokens() <= overlapTokens) {
                next--;
                overlap += segments.get(next).tokens();
            }
            start = Math.max(start + 1, next);
        }
        if (log.isDebugEnabled()) {
            log.debug("chunked text into {} chunks ({} chars, chunkTokens={}, overlap={} tokens)",
                    chunks.size(), cleaned.length(), chunkTokens, overlapTokens);
        }
        return chunks;
    }

    private static List<Segment> splitSegments(String text, int chunkTokens, int overlapTokens) {
        List<Segment> segments = new ArrayList<>();
        for (String sentence : splitSentences(text)) {
            int tokens = TOKENIZER.countTokens(sentence);
            if (tokens <= chunkTokens) {
                segments.add(new Segment(sentence, tokens));
            } else {
                // A single sentence larger than the budget (e.g. a long unpunctuated paragraph)
                // must be hard-split by tokens.
                for (String piece : splitByTokenWindow(sentence, chunkTokens, overlapTokens)) {
                    segments.add(new Segment(piece, TOKENIZER.countTokens(piece)));
                }
            }
        }
        return segments;
    }

    private static List<String> splitByTokenWindow(String text, int chunkTokens, int overlapTokens) {
        List<String> pieces = new ArrayList<>();
        IntArrayList tokens = TOKENIZER.encodeOrdinary(text);
        int total = tokens.size();
        int stride = Math.max(1, chunkTokens - overlapTokens);
        for (int start = 0; start < total; start += stride) {
            int end = Math.min(start + chunkTokens, total);
            IntArrayList window = new IntArrayList(end - start);
            for (int i = start; i < end; i++) {
                window.add(tokens.get(i));
            }
            String piece = stripBrokenEdges(TOKENIZER.decode(window));
            if (!piece.isEmpty()) {
                pieces.add(piece);
            }
            if (end >= total) {
                break;
            }
        }
        return pieces;
    }

    /** Splits on Chinese/Latin sentence endings, keeping the punctuation with the sentence. */
    private static List<String> splitSentences(String text) {
        List<String> sentences = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean boundary;
            if (SENTENCE_ENDINGS.indexOf(c) >= 0) {
                boundary = true;
            } else if (LATIN_SENTENCE_ENDINGS.indexOf(c) >= 0) {
                // Avoid splitting decimals/abbreviations like "3.14" or "e.g."
                boundary = i + 1 >= text.length() || Character.isWhitespace(text.charAt(i + 1));
            } else {
                boundary = false;
            }
            if (!boundary) {
                continue;
            }
            int end = i + 1;
            while (end < text.length() && CLOSING_MARKS.indexOf(text.charAt(end)) >= 0) {
                end++;
            }
            String sentence = text.substring(start, end).strip();
            if (!sentence.isEmpty()) {
                sentences.add(sentence);
            }
            start = end;
            i = end - 1;
        }
        if (start < text.length()) {
            String sentence = text.substring(start).strip();
            if (!sentence.isEmpty()) {
                sentences.add(sentence);
            }
        }
        return sentences;
    }

    /** Decoding a token window may cut a multi-byte character; drop the broken edges. */
    private static String stripBrokenEdges(String text) {
        int begin = 0;
        int end = text.length();
        while (begin < end && (Character.isWhitespace(text.charAt(begin)) || text.charAt(begin) == '�')) {
            begin++;
        }
        while (end > begin && (Character.isWhitespace(text.charAt(end - 1)) || text.charAt(end - 1) == '�')) {
            end--;
        }
        return text.substring(begin, end);
    }

    private static String cleanText(String text) {
        return (text == null ? "" : text).replaceAll("\\s+", " ").strip();
    }

    private record Segment(String text, int tokens) {
    }
}
