package com.xiafan.agent.repository;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;

/**
 * Maps an embedding ({@code List<Double>}) to either a pgvector {@code vector} column (the schema
 * created by fastApiProject/database.py) or a JSONB {@code embedding} column (this project's
 * schema.sql), so blog-agent can share the same PostgreSQL database as the FastAPI service.
 *
 * <p>Reading uses {@link ResultSet#getString(int)}: both {@code vector} and {@code jsonb} render as
 * the same {@code [0.1,0.2,...]} text. Writing binds the JSON array as an untyped
 * ({@link Types#OTHER}) parameter so PostgreSQL coerces it to the actual column type instead of
 * failing with "column embedding is of type vector but expression is of type jsonb".</p>
 */
public class EmbeddingTypeHandler extends BaseTypeHandler<List<Double>> {

    private static final ObjectMapper JSON = new ObjectMapper();

    public EmbeddingTypeHandler() {
    }

    public EmbeddingTypeHandler(Class<?> type) {
    }

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, List<Double> parameter, JdbcType jdbcType)
            throws SQLException {
        try {
            ps.setObject(i, JSON.writeValueAsString(parameter), Types.OTHER);
        } catch (Exception e) {
            throw new SQLException("Failed to serialize embedding vector", e);
        }
    }

    @Override
    public List<Double> getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return parse(rs.getString(columnName));
    }

    @Override
    public List<Double> getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return parse(rs.getString(columnIndex));
    }

    @Override
    public List<Double> getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return parse(cs.getString(columnIndex));
    }

    private static List<Double> parse(String text) throws SQLException {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return JSON.readValue(text, new TypeReference<List<Double>>() {
            });
        } catch (Exception e) {
            throw new SQLException("Failed to parse embedding vector from database: "
                    + text.substring(0, Math.min(120, text.length())), e);
        }
    }
}
