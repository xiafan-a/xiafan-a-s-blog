package com.xiafan.agent.service;

import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingType;
import com.xiafan.agent.config.AppProperties;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileProcessingServiceTest {

    private static final Encoding TOKENIZER = Encodings.newDefaultEncodingRegistry()
            .getEncoding(EncodingType.CL100K_BASE);

    private static FileProcessingService service(int chunkTokens, int overlapTokens) {
        AppProperties props = new AppProperties();
        props.getRag().setChunkTokens(chunkTokens);
        props.getRag().setChunkOverlapTokens(overlapTokens);
        return new FileProcessingService(props);
    }

    @Test
    void shortTextBecomesSingleChunk() {
        List<Map<String, Object>> chunks = service(500, 50)
                .chunkText("人工智能正在改变世界。这是一个测试文档。", Map.of("file_id", 1));

        assertEquals(1, chunks.size());
        assertEquals(0, chunks.get(0).get("chunk_index"));
        String content = String.valueOf(chunks.get(0).get("content"));
        assertTrue(content.startsWith("人工智能正在改变世界。"));
        assertTrue(content.endsWith("这是一个测试文档。"));
    }

    @Test
    void longTextIsSplitByTokensWithOverlap() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            text.append("第").append(i).append("句：向量检索需要先把文档切分成合适大小的片段，然后为每个片段生成向量。");
        }

        int chunkTokens = 100;
        List<Map<String, Object>> chunks = service(chunkTokens, 60)
                .chunkText(text.toString(), Map.of("file_id", 7, "source", "test.md"));

        assertTrue(chunks.size() > 1, "long text must be split into several chunks");
        for (int i = 0; i < chunks.size(); i++) {
            Map<String, Object> chunk = chunks.get(i);
            String content = String.valueOf(chunk.get("content"));
            assertFalse(content.isBlank());
            assertEquals(i, chunk.get("chunk_index"));
            assertTrue(TOKENIZER.countTokens(content) <= chunkTokens + 16,
                    "chunk " + i + " exceeds the token budget: " + TOKENIZER.countTokens(content));
            @SuppressWarnings("unchecked")
            Map<String, Object> metadata = (Map<String, Object>) chunk.get("metadata");
            assertEquals(7, metadata.get("file_id"));
            assertEquals("test.md", metadata.get("source"));
            assertEquals(((Integer) metadata.get("end_token")) - ((Integer) metadata.get("start_token")),
                    ((Number) metadata.get("token_count")).intValue());
        }
        // chunks overlap: the next chunk starts before the previous one ended
        @SuppressWarnings("unchecked")
        Map<String, Object> first = (Map<String, Object>) chunks.get(0).get("metadata");
        @SuppressWarnings("unchecked")
        Map<String, Object> second = (Map<String, Object>) chunks.get(1).get("metadata");
        assertTrue((Integer) second.get("start_token") < (Integer) first.get("end_token"),
                "consecutive chunks should overlap");
    }

    @Test
    void longUnpunctuatedParagraphFallsBackToTokenWindows() {
        String text = "词".repeat(3000);
        List<Map<String, Object>> chunks = service(100, 10).chunkText(text, Map.of());

        assertTrue(chunks.size() > 1);
        for (Map<String, Object> chunk : chunks) {
            assertTrue(TOKENIZER.countTokens(String.valueOf(chunk.get("content"))) <= 116);
        }
    }
}
