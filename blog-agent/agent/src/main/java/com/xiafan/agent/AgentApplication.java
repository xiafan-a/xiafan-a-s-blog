package com.xiafan.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.mybatis.spring.annotation.MapperScan;

@SpringBootApplication
@ConfigurationPropertiesScan
@MapperScan("com.xiafan.agent.repository")
public class AgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(AgentApplication.class, args);
    }

    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    /**
     * Spring Boot 4 converts HTTP request/response bodies with Jackson 3 ({@code tools.jackson}),
     * while the Jackson 2 {@link ObjectMapper} bean above is only used inside the services.
     * Without this customizer the HTTP layer keeps the default camelCase naming, so JSON fields
     * such as {@code knowledge_base_id} or {@code session_id} are silently ignored and fall back
     * to 0/null — for example the RAG endpoint then searches knowledge base 0 and never finds any
     * chunk. Apply the same snake_case contract the frontend and the FastAPI service use.
     */
    @Bean
    public JsonMapperBuilderCustomizer snakeCaseJsonMapperCustomizer() {
        return builder -> builder.propertyNamingStrategy(tools.jackson.databind.PropertyNamingStrategies.SNAKE_CASE);
    }

}
