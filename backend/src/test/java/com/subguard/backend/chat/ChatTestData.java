package com.subguard.backend.chat;

import com.subguard.backend.subscription.SubscriptionCandidateService.Candidate;
import com.subguard.backend.subscription.SubscriptionCandidateService.Payment;
import com.subguard.backend.subscription.SubscriptionCandidateService.Source;
import com.subguard.backend.subscription.SubscriptionCandidateService.Status;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

// 챗봇 테스트용 가짜 구독 후보와 가짜 LLM 응답
final class ChatTestData {

    private ChatTestData() {
    }

    static Candidate candidate(String name, String category, String amount, String usage) {
        Payment p1 = new Payment(LocalDate.of(2026, 11, 3), new BigDecimal(amount), "KRW", Source.CSV, "CSV");
        Payment p2 = new Payment(LocalDate.of(2026, 10, 3), new BigDecimal(amount), "KRW", Source.CSV, "CSV");
        return new Candidate(name, category, Status.ACTIVE, null, new BigDecimal(amount), false, "KRW",
                p1.date(), LocalDate.of(2026, 12, 3), true, null, null, 90, List.of(), List.of(Source.CSV), 2,
                List.of(name), "MONTHLY", 30.0, new BigDecimal(amount), List.of(p1, p2), List.of(p1, p2), List.of(),
                List.of(), true, null, usage);
    }

    static ChatResponse reply(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }
}
