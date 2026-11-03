package com.subguard.backend.subscription;

import com.subguard.backend.ai.AiServiceClient;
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

class DashboardServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 10, 20);

    private static AiServiceClient.NormalizedName dict(String name, String category) {
        return new AiServiceClient.NormalizedName(name, name, category, true, "dictionary");
    }

    private static final Map<String, AiServiceClient.NormalizedName> NORMALIZED = Map.of(
            "Netflix", dict("Netflix", "영상"),
            "KT", dict("KT", "통신"),
            "YouTube Premium", dict("YouTube Premium", "영상"),
            "배민클럽", dict("배민클럽", "멤버십"),
            "Claude", dict("Claude", "AI"),
            "Google One", dict("Google One", "클라우드"));

    private static Evidence csv(String name, String date, String amount) {
        return new Evidence(name, Source.CSV, Kind.PAID, new BigDecimal(amount), "KRW", LocalDate.parse(date), null);
    }

    private static Evidence mail(String name, Kind kind, String amount, String currency, String date, String next) {
        return new Evidence(name, Source.EMAIL, kind, amount == null ? null : new BigDecimal(amount), currency,
                date == null ? null : LocalDate.parse(date), next == null ? null : LocalDate.parse(next));
    }

    private static final List<Evidence> EVIDENCE = List.of(
            csv("Netflix", "2026-09-03", "17000"),
            csv("Netflix", "2026-10-03", "17000"),
            // KT는 10월 결제 전(다음 결제 10/25 예상)
            csv("KT", "2026-08-25", "55000"),
            csv("KT", "2026-09-25", "55000"),
            // 이번 달 새로 시작한 구독
            csv("YouTube Premium", "2026-10-15", "14900"),
            // 금액 없는 영수증
            mail("배민클럽", Kind.PAID, null, null, "2026-09-12", null),
            mail("배민클럽", Kind.PAID, null, null, "2026-10-12", null),
            // 외화 결제는 원화 합계에 넣지 않는다
            mail("Claude", Kind.PAID, "22", "USD", "2026-10-05", null),
            // 해지 예정인 구독은 개수만 따로 센다
            mail("Google One", Kind.PAID, "2400", "KRW", "2026-10-01", null),
            mail("Google One", Kind.CANCELLED, null, null, null, "2026-11-01"));

    private static DashboardService.Summary summary(Map<String, BigDecimal> edited) {
        SubscriptionCandidateService.Result result = SubscriptionCandidateService.compute(new ArrayList<>(EVIDENCE),
                NORMALIZED, TODAY, edited, Map.of(), SubscriptionCandidateServiceTest.FAKE);
        return DashboardService.compute(result.candidates(), TODAY);
    }

    @Test
    void sumsThisMonthPaymentsAndRemainingBillsAndComparesWithLastMonth() {
        DashboardService.Summary s = summary(Map.of());

        assertEquals(YearMonth.of(2026, 10), s.month());
        // 10월 결제: Netflix 17,000 + YouTube 14,900 + Google One 2,400(해지 예정이지만 이미 결제됨)
        assertEquals(new BigDecimal("34300"), s.paidThisMonth());
        // 10월 안에 남은 결제: KT 10/25 예상
        assertEquals(new BigDecimal("55000"), s.remainingThisMonth());
        assertEquals(new BigDecimal("89300"), s.expectedThisMonth());
        // 9월 결제: Netflix 17,000 + KT 55,000 (배민클럽은 금액 없음)
        assertEquals(new BigDecimal("72000"), s.lastMonth());
        assertEquals(new BigDecimal("17300"), s.change());
        assertEquals(24.0, s.changeRate());
        assertEquals(Map.of("USD", new BigDecimal("22")), s.foreignThisMonth());
        assertEquals(1, s.unknownAmountPayments());
    }

    @Test
    void countsActiveAndCancellingSubscriptionsAndMonthlyEquivalent() {
        DashboardService.Summary s = summary(Map.of());

        // 이용 중: Netflix, KT, YouTube Premium, 배민클럽, Claude / 해지 예정: Google One
        assertEquals(5, s.activeCount());
        assertEquals(1, s.cancellingCount());
        // 원화 구독의 월 환산 금액 합계(금액 모르는 배민클럽, 외화 Claude 제외)
        assertEquals(new BigDecimal("86900"), s.monthlyEquivalent());
    }

    @Test
    void upcomingPaymentsWithinThirtyDaysSortedByDate() {
        List<DashboardService.Upcoming> upcoming = summary(Map.of()).upcoming();

        assertEquals(List.of("KT", "Netflix", "Claude", "배민클럽", "YouTube Premium"),
                upcoming.stream().map(DashboardService.Upcoming::name).toList());
        assertEquals(LocalDate.of(2026, 10, 25), upcoming.get(0).date());
        assertTrue(upcoming.get(0).estimated());
        assertEquals("MONTHLY", upcoming.get(0).cycle());
    }

    @Test
    void userEnteredAmountFillsReceiptsWithoutAmount() {
        DashboardService.Summary s = summary(Map.of("배민클럽", new BigDecimal("3990")));

        assertEquals(0, s.unknownAmountPayments());
        assertEquals(new BigDecimal("38290"), s.paidThisMonth());
        assertEquals(new BigDecimal("75990"), s.lastMonth());
    }

    @Test
    void noPaymentsLastMonthGivesNoChangeRate() {
        DashboardService.Summary s = DashboardService.compute(List.of(), TODAY);
        assertEquals(BigDecimal.ZERO, s.expectedThisMonth());
        assertNull(s.changeRate());
        assertTrue(s.upcoming().isEmpty());
    }

    @Test
    void foreignPaymentsAreConvertedToWonWithTodaysRate() {
        SubscriptionCandidateService.Result result = SubscriptionCandidateService.compute(new ArrayList<>(EVIDENCE),
                NORMALIZED, TODAY, Map.of(), Map.of(), SubscriptionCandidateServiceTest.FAKE);
        ExchangeRateService.Rates fx = new ExchangeRateService.Rates(Map.of("USD", new BigDecimal("1325.28")),
                LocalDate.of(2026, 10, 26));
        DashboardService.Summary s = DashboardService.compute(result.candidates(), TODAY, fx);

        // Claude $22 × 1,325.28 = 29,156원을 이번 달 결제와 월 환산에 더한다
        assertEquals(new BigDecimal("63456"), s.paidThisMonth());
        assertEquals(Map.of(), s.foreignThisMonth());
        assertEquals(Map.of("USD", new BigDecimal("22")), s.convertedThisMonth());
        assertEquals(Map.of("USD", new BigDecimal("1325.28")), s.exchangeRates());
        assertEquals(LocalDate.of(2026, 10, 26), s.exchangeRateDate());
        assertEquals(new BigDecimal("116056"), s.monthlyEquivalent());
    }

    @Test
    void ratesFromWonBaseAreInvertedToWonPerUnit() {
        assertEquals(Map.of("USD", new BigDecimal("1325.28"), "JPY", new BigDecimal("8.42")),
                ExchangeRateService.invert(Map.of("USD", new BigDecimal("0.00075456"), "JPY", new BigDecimal("0.1188"))));
    }

    private static String describe(DashboardService.ChangeItem i) {
        return i.name() + " " + i.reason() + " " + i.diff();
    }

    @Test
    void changeIsExplainedPerSubscriptionAndAddsUpToTotalChange() {
        DashboardService.Summary s = summary(Map.of());

        // Netflix(9월·10월 17,000)·KT(9월 결제, 10/25 예정)는 그대로라 근거에 없다
        assertEquals(List.of("YouTube Premium NEW 14900", "Google One NEW 2400"),
                s.changes().stream().map(DashboardServiceTest::describe).toList());
        assertEquals(s.change(), s.changes().stream().map(DashboardService.ChangeItem::diff)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    @Test
    void cancelledSubscriptionAndMissingPaymentAreReasons() {
        Map<String, AiServiceClient.NormalizedName> normalized = Map.of(
                "Disney+", dict("Disney+", "영상"), "Netflix", dict("Netflix", "영상"), "KT", dict("KT", "통신"));
        List<Evidence> evidence = List.of(
                // 9/2 결제 후 해지(10/2 종료)
                mail("Disney+", Kind.PAID, "9900", "KRW", "2026-09-02", "2026-10-02"),
                mail("Disney+", Kind.CANCELLED, null, null, null, "2026-10-02"),
                // 9월 17,000 → 10월 17,500(가격 인상)
                csv("Netflix", "2026-09-03", "17000"),
                csv("Netflix", "2026-10-03", "17500"),
                // 8월·9월 결제, 메일에 다음 결제일이 11/01(10월 결제 없음)
                csv("KT", "2026-08-01", "55000"),
                mail("KT", Kind.PAID, "55000", "KRW", "2026-09-01", "2026-11-01"));
        SubscriptionCandidateService.Result result = SubscriptionCandidateService.compute(new ArrayList<>(evidence),
                normalized, TODAY, Map.of(), Map.of(), SubscriptionCandidateServiceTest.FAKE);
        DashboardService.Summary s = DashboardService.compute(result.candidates(), TODAY);

        assertEquals(List.of("KT NOT_YET -55000", "Disney+ CANCELLED -9900", "Netflix CHANGED 500"),
                s.changes().stream().map(DashboardServiceTest::describe).toList());
        assertEquals(LocalDate.of(2026, 10, 2), s.changes().get(1).cancelledOn());
        assertEquals(LocalDate.of(2026, 11, 1), s.changes().get(0).nextBillingOn());
        assertEquals(new BigDecimal("-64400"), s.change());
    }

    @Test
    void anomalyRequestCarriesRawPaymentsCancellationsTrialsAndCoverage() {
        Map<String, AiServiceClient.NormalizedName> normalized = Map.of(
                "YouTube Premium", dict("YouTube Premium", "영상"), "Disney+", dict("Disney+", "영상"),
                "Google AI Pro (Gemini)", dict("Google AI Pro (Gemini)", "AI"));
        List<Evidence> evidence = List.of(
                // 카드 내역에 같은 날 두 번 결제(중복 결제)
                csv("YouTube Premium", "2026-09-15", "14900"),
                csv("YouTube Premium", "2026-10-15", "14900"),
                csv("YouTube Premium", "2026-10-15", "14900"),
                new Evidence("Disney+", Source.EMAIL, Kind.PAID, new BigDecimal("9900"), "KRW", LocalDate.parse("2026-09-02"),
                        null, "NAVER", LocalDate.parse("2026-09-02"), false),
                new Evidence("Disney+", Source.EMAIL, Kind.CANCELLED, null, null, null, LocalDate.parse("2026-10-02"),
                        "NAVER", LocalDate.parse("2026-09-29"), false),
                // 무료 체험 안내(결제 예고) 메일
                new Evidence("Google AI Pro (Gemini)", Source.EMAIL, Kind.SCHEDULED, new BigDecimal("29000"), "KRW", null,
                        LocalDate.parse("2026-10-25"), "GMAIL", LocalDate.parse("2026-09-12"), true));
        SubscriptionCandidateService.Result result = SubscriptionCandidateService.compute(new ArrayList<>(evidence),
                normalized, TODAY, Map.of(), Map.of(), SubscriptionCandidateServiceTest.FAKE);
        AiServiceClient.AnomalyRequest request = DashboardService.anomalyRequest(result, TODAY);

        Map<String, AiServiceClient.AnomalySubscription> byName = new java.util.HashMap<>();
        request.subscriptions().forEach(x -> byName.put(x.name(), x));
        AiServiceClient.AnomalySubscription youtube = byName.get("YouTube Premium");
        assertEquals(2, youtube.payments().size());
        assertEquals(3, youtube.rawPayments().size());
        assertEquals("CSV", youtube.rawPayments().get(0).origin());
        assertTrue(youtube.known());

        AiServiceClient.AnomalySubscription disney = byName.get("Disney+");
        assertEquals(List.of(new AiServiceClient.AnomalyCancellation(LocalDate.parse("2026-09-29"),
                LocalDate.parse("2026-10-02"), false)), disney.cancellations());

        AiServiceClient.AnomalySubscription gemini = byName.get("Google AI Pro (Gemini)");
        assertEquals(List.of(LocalDate.parse("2026-09-12")), gemini.trialMails());
        assertEquals(LocalDate.parse("2026-10-25"), gemini.scheduledOn());

        assertEquals(Map.of("CSV", LocalDate.parse("2026-09-15"), "NAVER", LocalDate.parse("2026-09-02"),
                "GMAIL", LocalDate.parse("2026-09-12")), request.coverage());
        assertEquals(TODAY, request.today());
    }
}
