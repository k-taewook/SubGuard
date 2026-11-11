package com.subguard.backend.subscription;

import com.subguard.backend.ai.AiServiceClient;
import com.subguard.backend.subscription.SubscriptionCandidateService.Candidate;
import com.subguard.backend.subscription.SubscriptionCandidateService.Evidence;
import com.subguard.backend.subscription.SubscriptionCandidateService.Kind;
import com.subguard.backend.subscription.SubscriptionCandidateService.Source;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SpendingServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 10, 20);

    private static AiServiceClient.NormalizedName dict(String name, String category) {
        return new AiServiceClient.NormalizedName(name, name, category, true, "dictionary");
    }

    private static final Map<String, AiServiceClient.NormalizedName> NORMALIZED = Map.of(
            "Netflix", dict("Netflix", "영상"),
            "KT", dict("KT", "통신"),
            "YouTube Premium", dict("YouTube Premium", "영상"),
            "배민클럽", dict("배민클럽", "멤버십"),
            "Claude", dict("Claude", "AI"));

    private static Evidence csv(String name, String date, String amount) {
        return new Evidence(name, Source.CSV, Kind.PAID, new BigDecimal(amount), "KRW", LocalDate.parse(date), null);
    }

    private static Evidence mail(String name, String amount, String currency, String date) {
        return new Evidence(name, Source.EMAIL, Kind.PAID, amount == null ? null : new BigDecimal(amount), currency,
                LocalDate.parse(date), null);
    }

    private static final List<Evidence> EVIDENCE = List.of(
            // 6개월(5~10월) 밖의 결제는 넣지 않는다
            csv("Netflix", "2026-04-03", "13500"),
            csv("Netflix", "2026-05-03", "13500"),
            csv("Netflix", "2026-06-03", "13500"),
            csv("Netflix", "2026-07-03", "13500"),
            csv("Netflix", "2026-08-03", "13500"),
            csv("Netflix", "2026-09-03", "17000"),
            csv("Netflix", "2026-10-03", "17000"),
            // KT 10월 결제는 아직 전(10/25 예상) → 10월에 남은 예정으로 들어간다
            csv("KT", "2026-08-25", "55000"),
            csv("KT", "2026-09-25", "55000"),
            csv("YouTube Premium", "2026-10-15", "14900"),
            // 사전에 없는 가게는 '기타'
            csv("동네헬스장", "2026-09-05", "50000"),
            csv("동네헬스장", "2026-10-05", "50000"),
            // 금액 없는 영수증은 합계에 넣지 않고 세기만 한다
            mail("배민클럽", null, null, "2026-09-12"),
            mail("배민클럽", null, null, "2026-10-12"),
            mail("Claude", "22", "USD", "2026-10-05"));

    private static List<Candidate> candidates() {
        return SubscriptionCandidateService.compute(new ArrayList<>(EVIDENCE), NORMALIZED, TODAY,
                SubscriptionCandidateServiceTest.FAKE).candidates();
    }

    private static SpendingService.MonthTotal month(SpendingService.Spending s, int month) {
        return s.months().stream().filter(m -> m.month().equals(YearMonth.of(2026, month))).findFirst().orElseThrow();
    }

    @Test
    void splitsLastSixMonthsByMonthAndCategory() {
        SpendingService.Spending s = SpendingService.compute(candidates(), TODAY, ExchangeRateService.Rates.NONE);

        assertEquals(YearMonth.of(2026, 5), s.from());
        assertEquals(YearMonth.of(2026, 10), s.to());
        assertEquals(List.of(5, 6, 7, 8, 9, 10), s.months().stream().map(m -> m.month().getMonthValue()).toList());
        assertEquals(new BigDecimal("13500"), month(s, 5).total());
        // 8월: Netflix 13,500 + KT 55,000
        assertEquals(new BigDecimal("68500"), month(s, 8).total());
        // 9월: Netflix 17,000 + KT 55,000 + 헬스장 50,000
        assertEquals(new BigDecimal("122000"), month(s, 9).total());
        // 10월: Netflix 17,000 + YouTube 14,900 + 헬스장 50,000 + KT 남은 예정 55,000
        SpendingService.MonthTotal october = month(s, 10);
        assertTrue(october.current());
        assertEquals(new BigDecimal("136900"), october.total());
        assertEquals(new BigDecimal("55000"), october.remaining());
        assertEquals(List.of("통신", "기타", "영상"), List.copyOf(october.byCategory().keySet()));
        assertEquals(new BigDecimal("31900"), october.byCategory().get("영상"));
        assertFalse(month(s, 9).current());
        assertEquals(BigDecimal.ZERO, month(s, 9).remaining());
    }

    @Test
    void categoryTotalsHaveShareAndServicesLargestFirst() {
        SpendingService.Spending s = SpendingService.compute(candidates(), TODAY, ExchangeRateService.Rates.NONE);

        // 5~10월 합계: Netflix 88,000 + YouTube 14,900 + KT 165,000(예정 포함) + 헬스장 100,000
        assertEquals(new BigDecimal("367900"), s.total());
        assertEquals(new BigDecimal("61317"), s.monthlyAverage());
        assertEquals(List.of("통신", "영상", "기타"), s.categories().stream().map(SpendingService.CategoryTotal::category).toList());
        SpendingService.CategoryTotal video = s.categories().get(1);
        assertEquals(new BigDecimal("102900"), video.amount());
        assertEquals(28.0, video.share());
        assertEquals(List.of("Netflix", "YouTube Premium"),
                video.services().stream().map(SpendingService.ServiceTotal::name).toList());
        assertEquals(6, video.services().get(0).payments());
        // KT: 결제 2건 + 10월 남은 예정(결제 수에는 넣지 않음)
        SpendingService.ServiceTotal kt = s.categories().get(0).services().get(0);
        assertEquals(new BigDecimal("165000"), kt.amount());
        assertEquals(2, kt.payments());
    }

    @Test
    void unknownAmountsAreCountedAndForeignIsConvertedWhenRateExists() {
        SpendingService.Spending none = SpendingService.compute(candidates(), TODAY, ExchangeRateService.Rates.NONE);
        assertEquals(2, none.unknownAmountPayments());
        assertEquals(Map.of("USD", new BigDecimal("22")), none.foreign());
        assertNull(none.exchangeRateDate());

        ExchangeRateService.Rates fx = new ExchangeRateService.Rates(Map.of("USD", new BigDecimal("1400")),
                LocalDate.of(2026, 10, 19));
        SpendingService.Spending converted = SpendingService.compute(candidates(), TODAY, fx);
        assertTrue(converted.foreign().isEmpty());
        assertEquals(new BigDecimal("30800"), month(converted, 10).byCategory().get("AI"));
        assertEquals(Map.of("USD", new BigDecimal("1400")), converted.exchangeRates());
        assertEquals(LocalDate.of(2026, 10, 19), converted.exchangeRateDate());
    }

    @Test
    void dashboardTrendMatchesSpendingAndThisMonthExpected() {
        List<Candidate> candidates = candidates();
        DashboardService.Summary summary = DashboardService.compute(candidates, TODAY);
        SpendingService.Spending spending = SpendingService.compute(candidates, TODAY, ExchangeRateService.Rates.NONE);

        assertEquals(spending.months(), summary.trend());
        // 대시보드 '이번 달 예상'과 지출 분석의 이번 달 합계가 같다
        assertEquals(summary.expectedThisMonth(), month(spending, 10).total());
        assertEquals(summary.lastMonth(), month(spending, 9).total());
    }
}
