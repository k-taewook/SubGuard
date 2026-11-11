package com.subguard.backend.chat;

import com.subguard.backend.ai.AiServiceClient;
import com.subguard.backend.subscription.DashboardService.Summary;
import com.subguard.backend.subscription.DashboardService.Upcoming;
import com.subguard.backend.subscription.SubscriptionCandidateService.Candidate;
import com.subguard.backend.subscription.SubscriptionCandidateService.Payment;
import com.subguard.backend.subscription.SubscriptionCandidateService.Source;
import com.subguard.backend.subscription.SubscriptionCandidateService.Status;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// 템플릿의 {myData}에 들어가는 글이 이번 달 숫자·구독 목록·다가오는 결제·알림을 담는지 확인한다
class MyDataServiceTest {

    private static Candidate candidate(String name, Status status, String amount, String cycle, LocalDate next) {
        Payment paid = new Payment(LocalDate.of(2026, 10, 15), new BigDecimal(amount), "KRW", Source.CSV, "CSV");
        return new Candidate(name, "영상", status, null, new BigDecimal(amount), false, "KRW",
                LocalDate.of(2026, 10, 15), next, false, null, null, 90, List.of(), List.of(Source.CSV), 1,
                List.of(name), cycle, 30.0, new BigDecimal(amount), List.of(paid), List.of(paid), List.of(), List.of(),
                true);
    }

    @Test
    void describesSummaryCandidatesUpcomingAndAlerts() {
        LocalDate next = LocalDate.of(2026, 11, 15);
        Summary summary = new Summary(YearMonth.of(2026, 11), new BigDecimal("4900"), new BigDecimal("17000"),
                new BigDecimal("21900"), new BigDecimal("21900"), BigDecimal.ZERO, 0.0, Map.of(), Map.of(), Map.of(),
                null, 0, 2, 0, new BigDecimal("21900"),
                List.of(new Upcoming("넷플릭스", next, new BigDecimal("17000"), "KRW", false, "MONTHLY")),
                List.of(),
                List.of(new AiServiceClient.Alert("넷플릭스", "PRICE_CHANGE", "WARN", next, "가격이 올랐어요", "",
                        new BigDecimal("17000"), new BigDecimal("13500"), "KRW")),
                List.of());

        String text = MyDataService.describe(
                List.of(candidate("넷플릭스", Status.ACTIVE, "17000", "MONTHLY", next),
                        candidate("왓챠", Status.CANCELLING, "4900", null, LocalDate.of(2026, 11, 30))),
                summary);

        assertThat(text)
                .contains("이번 달 구독 지출 예상: 21,900원 (결제 완료 4,900원, 남은 결제 예정 17,000원)")
                .contains("이용 중인 구독 2개, 해지 예정 0개")
                .contains("- 넷플릭스 (영상): 이용 중, 17,000원, 매월, 마지막 결제 2026-10-15, 다음 결제 2026-11-15")
                .contains("- 왓챠 (영상): 해지 예정, 4,900원, 마지막 결제 2026-10-15, 해지일 2026-11-30")
                .contains("- 2026-11-15 넷플릭스 17,000원")
                .contains("- 넷플릭스: 가격이 올랐어요");
    }

    @Test
    void saysSoWhenNoSubscriptionsFound() {
        Summary empty = new Summary(YearMonth.of(2026, 11), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, null, Map.of(), Map.of(), Map.of(), null, 0, 0, 0, BigDecimal.ZERO,
                List.of(), List.of(), List.of(), List.of());

        assertThat(MyDataService.describe(List.of(), empty)).contains("찾은 구독 없음");
    }
}
