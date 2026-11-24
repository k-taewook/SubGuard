package com.subguard.backend.chat;

import com.subguard.backend.domain.User;
import com.subguard.backend.subscription.SubscriptionCandidateService.Candidate;
import com.subguard.backend.subscription.SubscriptionCandidateService.Payment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

// 챗봇 RAG(Spring AI 수업 5주차: VectorStore에 Document+metadata 저장, SearchRequest의 topK·threshold·filterExpression으로 검색).
// 공용 해지 안내와 이 사용자의 결제 요약을 pgvector에 넣고, 질문과 가까운 자료를 찾는다.
// 결제 데이터가 바뀌면 다음 질문 때 그 사용자 문서만 자동으로 다시 넣는다(수업 때의 "내 데이터 넣기" 버튼 대신)
@Service
public class RagService {

    private static final Logger log = LoggerFactory.getLogger(RagService.class);

    static final int TOP_K = 5;
    static final double THRESHOLD = 0.45;

    // type: guide(해지 안내) 또는 payment(내 결제), score: 질문과의 유사도
    public record Source(String type, String service, String text, Double score) {
    }

    // available이 false면 pgvector나 Ollama에 연결하지 못해 자료를 찾지 못한 것
    public record Found(List<Source> sources, boolean available) {
    }

    private final VectorStore vectorStore;
    private final AtomicBoolean guidesIndexed = new AtomicBoolean(false);
    // 사용자마다 마지막으로 넣은 결제 문서의 내용 지문(같으면 다시 넣지 않는다)
    private final Map<Long, Integer> indexed = new ConcurrentHashMap<>();

    // VectorStore는 @Lazy: 서버 시작 때 pgvector에 연결하지 않고 처음 쓸 때 연결한다
    public RagService(@Lazy VectorStore vectorStore) {
        this.vectorStore = vectorStore;
    }

    // dataAvailable이 false(ai-service가 꺼져 구독을 계산하지 못함)면 예전에 넣은 결제 문서를 지우지 않고 그대로 검색한다
    public Found search(User user, String question, List<Candidate> candidates, boolean dataAvailable) {
        try {
            if (guidesIndexed.compareAndSet(false, true)) {
                vectorStore.add(CancelGuides.documents());
            }
            if (dataAvailable) {
                reindexIfChanged(user.getId(), candidates);
            }
            List<Document> found = vectorStore.similaritySearch(SearchRequest.builder()
                    .query(question)
                    .topK(TOP_K)
                    .similarityThreshold(THRESHOLD)
                    // 공용 해지 안내 + 내 결제 문서만. 다른 사용자의 결제 문서는 검색 대상에서 빠진다
                    .filterExpression(filterFor(user.getId()))
                    .build());
            return new Found(found.stream()
                    .map(d -> new Source(String.valueOf(d.getMetadata().get("type")),
                            String.valueOf(d.getMetadata().get("service")), d.getText(), d.getScore()))
                    .toList(), true);
        } catch (RuntimeException e) {
            // 해지 안내를 넣다가 실패했으면 다음에 다시 넣는다
            guidesIndexed.set(false);
            log.warn("벡터 DB·임베딩 실패(pgvector·Ollama 확인): {}", e.getClass().getSimpleName());
            return new Found(List.of(), false);
        }
    }

    private void reindexIfChanged(Long userId, List<Candidate> candidates) {
        List<Document> docs = paymentDocuments(userId, candidates);
        int fingerprint = docs.stream().map(Document::getText).toList().hashCode();
        if (Objects.equals(indexed.get(userId), fingerprint)) {
            return;
        }
        vectorStore.delete("type == 'payment' && userId == '" + userId + "'");
        if (!docs.isEmpty()) {
            vectorStore.add(docs);
        }
        indexed.put(userId, fingerprint);
    }

    // 프롬프트의 {references}에 넣을 글
    static String references(Found found) {
        if (!found.available()) {
            return "(자료 검색을 못 했다. pgvector·Ollama가 꺼져 있음. 구독 데이터만으로 답한다)";
        }
        if (found.sources().isEmpty()) {
            return "(찾은 자료 없음)";
        }
        StringBuilder sb = new StringBuilder();
        for (Source s : found.sources()) {
            sb.append("- ").append("guide".equals(s.type()) ? "[해지 안내] " : "[내 결제] ").append(s.text()).append('\n');
        }
        return sb.toString();
    }

    static String filterFor(Long userId) {
        return "type == 'guide' || (type == 'payment' && userId == '" + userId + "')";
    }

    // 구독마다 한 문서(금액·주기·결제 기록), 달마다 한 문서(그 달에 결제한 구독). 메일 원문·카드번호는 넣지 않는다
    static List<Document> paymentDocuments(Long userId, List<Candidate> candidates) {
        String uid = String.valueOf(userId);
        List<Document> docs = new ArrayList<>();
        Map<YearMonth, List<String>> byMonth = new TreeMap<>();
        for (Candidate c : candidates) {
            List<Payment> paid = c.payments().stream().filter(p -> p.date() != null).toList();
            StringBuilder text = new StringBuilder("내 구독 ").append(c.name());
            if (c.category() != null) text.append(" (").append(c.category()).append(')');
            text.append(": 상태 ").append(c.status());
            if (c.amount() != null) text.append(", 금액 ").append(MyDataService.money(c.amount(), c.currency()));
            if (c.cycle() != null) text.append(", 주기 ").append(c.cycle());
            if (c.nextBillingOn() != null) text.append(", 다음 결제(또는 해지)일 ").append(c.nextBillingOn());
            text.append(", 결제 ").append(paid.size()).append("회");
            if (!paid.isEmpty()) {
                text.append(" (").append(String.join(", ", paid.stream()
                        .map(p -> p.date() + " " + MyDataService.money(p.amount(), p.currency())).toList())).append(')');
            }
            docs.add(Document.builder()
                    .id(CancelGuides.id("payment:" + uid + ":" + c.name()))
                    .text(text.toString())
                    .metadata(Map.<String, Object>of("type", "payment", "userId", uid, "service", c.name()))
                    .build());
            for (Payment p : paid) {
                byMonth.computeIfAbsent(YearMonth.from(p.date()), k -> new ArrayList<>())
                        .add(c.name() + " " + MyDataService.money(p.amount(), p.currency()) + "(" + p.date() + ")");
            }
        }
        byMonth.forEach((month, items) -> docs.add(Document.builder()
                .id(CancelGuides.id("payment:" + uid + ":" + month))
                .text(month.getYear() + "년 " + month.getMonthValue() + "월(" + month + ")에 결제한 내 구독: "
                        + String.join(", ", items))
                .metadata(Map.<String, Object>of("type", "payment", "userId", uid, "service", "월별",
                        "yearMonth", month.toString()))
                .build()));
        return docs;
    }
}
