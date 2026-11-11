package com.subguard.backend.chat;

import com.subguard.backend.domain.User;
import com.subguard.backend.subscription.SubscriptionCandidateService;
import com.subguard.backend.subscription.SubscriptionCandidateService.Candidate;
import com.subguard.backend.subscription.SubscriptionCandidateService.Payment;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

// 챗봇 RAG(Spring AI 수업 5주차: VectorStore에 Document+metadata 저장, SearchRequest의 topK·threshold·filterExpression으로 검색)
@Service
public class RagService {

    static final int TOP_K = 5;
    static final double THRESHOLD = 0.45;

    static final String SYSTEM = """
            너는 SubGuard의 구독 관리 도우미야. 아래 [참고 자료]만 근거로 한국어로 짧게 답해 줘.
            참고 자료에 없는 금액·날짜·해지 방법은 지어내지 말고 "가진 자료에서는 찾지 못했어요"라고 말해 줘.
            해지 방법 안내는 메뉴 이름이 바뀔 수 있으니 실제 앱 화면에서 확인하라고 덧붙여 줘.
            채팅 화면은 마크다운을 그리지 못하니 **, #, 표 없이 줄바꿈과 '-' 목록만 써 줘.

            [참고 자료]
            """;

    private static final NumberFormat NUMBER = NumberFormat.getNumberInstance(Locale.KOREA);
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    public record Source(String type, String service, String text, Double score) {
    }

    public record RagAnswer(String answer, List<Source> sources) {
    }

    public record IndexResult(int guides, int payments) {
    }

    private final VectorStore vectorStore;
    private final ChatClient chatClient;
    private final SubscriptionCandidateService candidateService;

    // VectorStore는 @Lazy: 서버 시작 때 pgvector에 연결하지 않고 처음 쓸 때 연결한다
    public RagService(@Lazy VectorStore vectorStore, ChatClient.Builder chatClientBuilder,
                      SubscriptionCandidateService candidateService) {
        this.vectorStore = vectorStore;
        this.chatClient = chatClientBuilder.build();
        this.candidateService = candidateService;
    }

    // 해지 안내(공용)와 이 사용자의 결제 요약을 벡터 DB에 넣는다. 사용자 문서는 지우고 새로 넣어 지금 데이터와 맞춘다
    public IndexResult index(User user) {
        List<Document> payments = paymentDocuments(user.getId(), candidateService.candidates(user).candidates());
        try {
            vectorStore.add(CancelGuides.documents());
            vectorStore.delete("type == 'payment' && userId == '" + user.getId() + "'");
            if (!payments.isEmpty()) {
                vectorStore.add(payments);
            }
        } catch (RuntimeException e) {
            throw new VectorUnavailableException(e);
        }
        return new IndexResult(CancelGuides.documents().size(), payments.size());
    }

    public RagAnswer ask(User user, String question) {
        List<Document> found;
        try {
            found = vectorStore.similaritySearch(SearchRequest.builder()
                    .query(question)
                    .topK(TOP_K)
                    .similarityThreshold(THRESHOLD)
                    // 공용 해지 안내 + 내 결제 문서만. 다른 사용자의 결제 문서는 검색 대상에서 빠진다
                    .filterExpression(filterFor(user.getId()))
                    .build());
        } catch (RuntimeException e) {
            throw new VectorUnavailableException(e);
        }
        // "지난달"·"이번 달" 같은 말은 벡터 검색이 날짜로 바꿔 주지 못하므로, 오늘 날짜를 알려 LLM이 계산하게 한다
        StringBuilder context = new StringBuilder("오늘 날짜: ").append(LocalDate.now(KST)).append('\n').append(SYSTEM);
        if (found.isEmpty()) {
            context.append("(찾은 자료 없음)\n");
        }
        for (Document d : found) {
            context.append("- ").append(d.getText()).append('\n');
        }
        String answer = chatClient.prompt()
                .messages(new SystemMessage(context.toString()))
                .user(question)
                .call()
                .content();
        List<Source> sources = found.stream()
                .map(d -> new Source(String.valueOf(d.getMetadata().get("type")),
                        String.valueOf(d.getMetadata().get("service")), d.getText(), d.getScore()))
                .toList();
        return new RagAnswer(answer, sources);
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
            if (c.amount() != null) text.append(", 금액 ").append(money(c.amount(), c.currency()));
            if (c.cycle() != null) text.append(", 주기 ").append(c.cycle());
            if (c.nextBillingOn() != null) text.append(", 다음 결제(또는 해지)일 ").append(c.nextBillingOn());
            text.append(", 결제 ").append(paid.size()).append("회");
            if (!paid.isEmpty()) {
                text.append(" (").append(String.join(", ", paid.stream()
                        .map(p -> p.date() + " " + money(p.amount(), p.currency())).toList())).append(')');
            }
            docs.add(Document.builder()
                    .id(CancelGuides.id("payment:" + uid + ":" + c.name()))
                    .text(text.toString())
                    .metadata(Map.<String, Object>of("type", "payment", "userId", uid, "service", c.name()))
                    .build());
            for (Payment p : paid) {
                byMonth.computeIfAbsent(YearMonth.from(p.date()), k -> new ArrayList<>())
                        .add(c.name() + " " + money(p.amount(), p.currency()) + "(" + p.date() + ")");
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

    private static String money(BigDecimal amount, String currency) {
        if (amount == null) return "금액 모름";
        if (currency == null || currency.equals("KRW")) return NUMBER.format(amount) + "원";
        return currency + " " + amount.stripTrailingZeros().toPlainString();
    }

    // pgvector(5432)나 Ollama(bge-m3)에 연결하지 못했을 때
    public static class VectorUnavailableException extends RuntimeException {
        public VectorUnavailableException(Throwable cause) {
            super(cause);
        }
    }
}
