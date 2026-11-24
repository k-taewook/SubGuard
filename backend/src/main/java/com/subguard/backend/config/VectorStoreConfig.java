package com.subguard.backend.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.springframework.ai.vectorstore.pgvector.PgVectorStore.PgDistanceType.COSINE_DISTANCE;
import static org.springframework.ai.vectorstore.pgvector.PgVectorStore.PgIndexType.HNSW;

// 챗봇 RAG용 벡터 저장소(Spring AI 수업 5주차를 13주차 챗봇에 연결). MySQL과 별도인 PostgreSQL+pgvector에 subguard 스키마로 둔다.
// DataSource를 빈으로 등록하면 Boot의 MySQL DataSource 자동 설정이 꺼지므로, PostgreSQL 연결은 여기서만 쓰는 내부 객체로 만든다
@Configuration
public class VectorStoreConfig {

    // bge-m3 임베딩 차원
    static final int DIMENSIONS = 1024;

    // @Lazy: 처음 쓸 때 만든다. pgvector가 꺼져 있어도 서버는 뜨고 챗봇 RAG만 실패 안내를 한다
    @Bean
    @Lazy
    public VectorStore vectorStore(EmbeddingModel embeddingModel,
                                   @Value("${app.vector-db.url}") String url,
                                   @Value("${app.vector-db.username}") String username,
                                   @Value("${app.vector-db.password}") String password) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(url);
        config.setUsername(username);
        config.setPassword(password);
        config.setMaximumPoolSize(3);
        config.setPoolName("vector-db");
        JdbcTemplate jdbcTemplate = new JdbcTemplate(new HikariDataSource(config));

        return PgVectorStore.builder(jdbcTemplate, embeddingModel)
                .schemaName("subguard")
                .dimensions(DIMENSIONS)
                .distanceType(COSINE_DISTANCE)
                .indexType(HNSW)
                .initializeSchema(true)
                .build();
    }
}
