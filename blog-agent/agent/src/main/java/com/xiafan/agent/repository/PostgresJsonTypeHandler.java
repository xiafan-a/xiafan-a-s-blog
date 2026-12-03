package com.xiafan.agent.repository;

import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.type.JdbcType;

import java.lang.reflect.Field;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;

/**
 * Writes JSON fields (chunk_metadata, file_metadata, sources, ...) as PostgreSQL {@code json}
 * or {@code jsonb} values.
 *
 * <p>The value is bound as an untyped ({@link Types#OTHER}) parameter so PostgreSQL coerces it to
 * the actual column type. This matters because the shared fastApiProject database was created by
 * SQLAlchemy with plain {@code JSON} columns, while this project's schema.sql uses {@code JSONB};
 * the same handler must work against both.</p>
 */
public class PostgresJsonTypeHandler extends JacksonTypeHandler {

    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    public PostgresJsonTypeHandler(Class<?> type) {
        super(type);
    }

    public PostgresJsonTypeHandler(Class<?> type, Field field) {
        super(type, field);
    }

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, Object parameter, JdbcType jdbcType)
            throws SQLException {
        try {
            ps.setObject(i, JSON.writeValueAsString(parameter), Types.OTHER);
        } catch (JsonProcessingException e) {
            throw new SQLException("Failed to serialize JSON value", e);
        }
    }
}
