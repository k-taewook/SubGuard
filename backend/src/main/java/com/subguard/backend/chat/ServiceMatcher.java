package com.subguard.backend.chat;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

// 서비스명 매칭(Spring AI 수업 6주차 기법: 임베딩 벡터를 pgvector에 SQL로 넣고 <=> 코사인 거리로 가장 가까운 것을 찾아 기준값으로 판정).
// 얼굴 대신 "넷플"·"유튭 프리미엄" 같은 서비스 이름을 bge-m3로 벡터화한다
@Service
public class ServiceMatcher {

    private static final Logger log = LoggerFactory.getLogger(ServiceMatcher.class);

    // 이 거리 이하면 같은 서비스로 본다(실습의 로그인 0.6처럼 실험으로 정한 값)
    static final double MATCH_MAX_DISTANCE = 0.4;
    // 내 서비스를 추가할 때 이보다 가까운 것이 있으면 이미 있는 것으로 본다(실습의 가입 중복 체크 0.3)
    static final double DUPLICATE_MAX_DISTANCE = 0.3;
    static final int NEAREST = 3;

    // 가까운 서비스 하나. distance가 작을수록 비슷하다(0이면 같은 뜻). subscription=false면 구독이 아닌 가맹점
    public record Nearest(String name, String category, String alias, boolean subscription, double distance) {
    }

    // matched가 null이면 기준값 안에 드는 서비스가 없다. subscription=false면 구독이 아닌 가맹점(스타벅스 등)에 맞은 것
    public record MatchResult(String input, String matched, String category, Boolean subscription, Double distance,
                              List<Nearest> nearest) {
    }

    private final EmbeddingModel embeddingModel;
    private final String url;
    private final String username;
    private final String password;
    private JdbcTemplate jdbcTemplate;

    public ServiceMatcher(EmbeddingModel embeddingModel,
                          @Value("${app.vector-db.url}") String url,
                          @Value("${app.vector-db.username}") String username,
                          @Value("${app.vector-db.password}") String password) {
        this.embeddingModel = embeddingModel;
        this.url = url;
        this.username = username;
        this.password = password;
    }

    public MatchResult match(Long userId, String text) {
        try {
            JdbcTemplate jdbc = ready();
            String vector = toVector(embeddingModel.embed(text));
            String sql = """
                    SELECT name, category, alias, subscription, (embedding <=> ?::vector) AS distance
                    FROM subguard.service_catalog
                    WHERE user_id IS NULL OR user_id = ?
                    ORDER BY embedding <=> ?::vector
                    LIMIT ?
                    """;
            List<Nearest> rows = jdbc.query(sql, (rs, i) -> new Nearest(rs.getString("name"),
                    rs.getString("category"), rs.getString("alias"), rs.getBoolean("subscription"),
                    rs.getDouble("distance")),
                    vector, String.valueOf(userId), vector, NEAREST * 3);
            return decide(text, rows);
        } catch (RuntimeException e) {
            throw new MatchUnavailableException(e);
        }
    }

    // 가장 가까운 별칭의 거리로 판정한다. 같은 서비스의 별칭이 여러 개 걸리면 가장 가까운 것 하나만 남긴다
    static MatchResult decide(String input, List<Nearest> rows) {
        Map<String, Nearest> byName = new LinkedHashMap<>();
        for (Nearest n : rows) {
            byName.merge(n.name(), n, (a, b) -> a.distance() <= b.distance() ? a : b);
        }
        List<Nearest> nearest = byName.values().stream().limit(NEAREST).toList();
        if (nearest.isEmpty() || nearest.get(0).distance() > MATCH_MAX_DISTANCE) {
            return new MatchResult(input, null, null, null, nearest.isEmpty() ? null : nearest.get(0).distance(),
                    nearest);
        }
        Nearest best = nearest.get(0);
        return new MatchResult(input, best.name(), best.category(), best.subscription(), best.distance(), nearest);
    }

    // 사전에 없는 내 서비스(동네헬스장 등)를 추가한다. 비슷한 것이 이미 있으면 넣지 않고 그 이름을 돌려준다
    public String addMine(Long userId, String name, String category) {
        MatchResult nearest = match(userId, name);
        if (!nearest.nearest().isEmpty() && nearest.nearest().get(0).distance() < DUPLICATE_MAX_DISTANCE) {
            return "이미 비슷한 서비스 '" + nearest.nearest().get(0).name() + "'가 있어요(거리 "
                    + String.format("%.2f", nearest.nearest().get(0).distance()) + ").";
        }
        try {
            ready().update("""
                    INSERT INTO subguard.service_catalog (name, category, alias, user_id, embedding)
                    VALUES (?, ?, ?, ?, ?::vector)
                    """, name, category, name, String.valueOf(userId), toVector(embeddingModel.embed(name)));
        } catch (RuntimeException e) {
            throw new MatchUnavailableException(e);
        }
        return "'" + name + "'을(를) 내 서비스 사전에 추가했어요.";
    }

    // 처음 쓸 때 PostgreSQL에 연결하고, 테이블이 없으면 만들고, 기본 사전이 비어 있으면 별칭마다 벡터를 넣는다
    private synchronized JdbcTemplate ready() {
        if (jdbcTemplate != null) {
            return jdbcTemplate;
        }
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(url);
        config.setUsername(username);
        config.setPassword(password);
        config.setMaximumPoolSize(3);
        config.setPoolName("service-match-db");
        JdbcTemplate jdbc = new JdbcTemplate(new HikariDataSource(config));
        jdbc.execute("CREATE EXTENSION IF NOT EXISTS vector");
        jdbc.execute("CREATE SCHEMA IF NOT EXISTS subguard");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS subguard.service_catalog (
                    id BIGSERIAL PRIMARY KEY,
                    name TEXT NOT NULL,
                    category TEXT,
                    alias TEXT NOT NULL,
                    user_id TEXT,
                    subscription BOOLEAN NOT NULL DEFAULT true,
                    embedding vector(1024) NOT NULL
                )""");
        jdbc.execute("ALTER TABLE subguard.service_catalog ADD COLUMN IF NOT EXISTS subscription BOOLEAN NOT NULL DEFAULT true");
        jdbc.execute("""
                CREATE INDEX IF NOT EXISTS service_catalog_embedding_idx
                ON subguard.service_catalog USING hnsw (embedding vector_cosine_ops)""");
        seedMissing(jdbc);
        jdbcTemplate = jdbc;
        return jdbc;
    }

    // 기본 사전 중 아직 테이블에 없는 별칭만 벡터로 바꿔 넣는다(사전에 항목을 더해도 다시 만들 필요 없음)
    private void seedMissing(JdbcTemplate jdbc) {
        Set<String> existing = new HashSet<>(jdbc.queryForList(
                "SELECT alias FROM subguard.service_catalog WHERE user_id IS NULL", String.class));
        List<Object[]> rows = new ArrayList<>();
        List<String> aliases = new ArrayList<>();
        for (ServiceCatalog.Entry e : ServiceCatalog.SEED) {
            for (String alias : e.aliases()) {
                if (existing.add(alias)) {
                    aliases.add(alias);
                    rows.add(new Object[]{e.name(), e.category(), alias, e.subscription(), null});
                }
            }
        }
        if (rows.isEmpty()) {
            return;
        }
        List<float[]> vectors = embeddingModel.embed(aliases);
        for (int i = 0; i < rows.size(); i++) {
            rows.get(i)[4] = toVector(vectors.get(i));
        }
        jdbc.batchUpdate("""
                INSERT INTO subguard.service_catalog (name, category, alias, subscription, embedding)
                VALUES (?, ?, ?, ?, ?::vector)
                """, rows);
        log.info("서비스 사전 벡터 {}줄을 넣었습니다", rows.size());
    }

    // 실습과 같은 방식: float[]를 "[0.1,0.2,...]" 글로 바꿔 ?::vector로 넘긴다
    static String toVector(float[] vector) {
        return Arrays.toString(vector).replace(" ", "");
    }

    // pgvector(5432)나 Ollama(bge-m3)에 연결하지 못했을 때
    public static class MatchUnavailableException extends RuntimeException {
        public MatchUnavailableException(Throwable cause) {
            super(cause);
        }
    }
}
