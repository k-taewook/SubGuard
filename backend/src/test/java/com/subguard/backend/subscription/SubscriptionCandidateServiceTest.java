package com.subguard.backend.subscription;

import com.subguard.backend.ai.AiServiceClient;
import com.subguard.backend.subscription.SubscriptionCandidateService.Candidate;
import com.subguard.backend.subscription.SubscriptionCandidateService.Evidence;
import com.subguard.backend.subscription.SubscriptionCandidateService.Kind;
import com.subguard.backend.subscription.SubscriptionCandidateService.Source;
import com.subguard.backend.subscription.SubscriptionCandidateService.Status;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SubscriptionCandidateServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 9, 20);

    private static AiServiceClient.NormalizedName dict(String raw, String name, String category) {
        return new AiServiceClient.NormalizedName(raw, name, category, true, "dictionary");
    }

    // ai-service 정규화 결과를 흉내 낸 것
    private static final Map<String, AiServiceClient.NormalizedName> NORMALIZED = Map.of(
            "넷플릭스", dict("넷플릭스", "Netflix", "영상"),
            "Netflix", dict("Netflix", "Netflix", "영상"),
            "KT통신요금", dict("KT통신요금", "KT", "통신"),
            "Google One", dict("Google One", "Google One", "클라우드"),
            "iCloud", dict("iCloud", "iCloud", "클라우드"),
            "카카오톡 톡클라우드", dict("카카오톡 톡클라우드", "카카오톡 톡클라우드", "클라우드"),
            "카카오 My", new AiServiceClient.NormalizedName("카카오 My", "카카오 My", null, false, "cleaned"),
            "스타벅스", new AiServiceClient.NormalizedName("스타벅스", "스타벅스", null, false, "cleaned"),
            "스타벅스 강남점", new AiServiceClient.NormalizedName("스타벅스 강남점", "스타벅스", null, false, "similarity"));

    private static Evidence csv(String name, String date, String amount) {
        return new Evidence(name, Source.CSV, Kind.PAID, new BigDecimal(amount), "KRW", LocalDate.parse(date), null);
    }

    private static Evidence mail(String name, Kind kind, String amount, String date, String next) {
        return new Evidence(name, Source.EMAIL, kind, amount == null ? null : new BigDecimal(amount), "KRW",
                date == null ? null : LocalDate.parse(date), next == null ? null : LocalDate.parse(next));
    }

    private static Candidate find(SubscriptionCandidateService.Result result, String name) {
        return result.candidates().stream().filter(c -> c.name().equals(name)).findFirst().orElse(null);
    }

    // ai-service /periodicity를 흉내 낸 것: 결제 간격 중앙값이 26~35일이고 간격이 모두 그 안이면 매월, 350~380일이면 매년
    static List<AiServiceClient.Periodicity> fakePeriodicity(List<AiServiceClient.PaymentSeries> series) {
        List<AiServiceClient.Periodicity> results = new ArrayList<>();
        for (AiServiceClient.PaymentSeries s : series) {
            List<LocalDate> days = s.dates().stream().distinct().sorted().toList();
            List<Long> gaps = new ArrayList<>();
            for (int i = 1; i < days.size(); i++) {
                gaps.add(java.time.temporal.ChronoUnit.DAYS.between(days.get(i - 1), days.get(i)));
            }
            List<Long> sorted = gaps.stream().sorted().toList();
            double median = sorted.size() % 2 == 1 ? sorted.get(sorted.size() / 2)
                    : (sorted.get(sorted.size() / 2 - 1) + sorted.get(sorted.size() / 2)) / 2.0;
            String cycle = null;
            if (gaps.stream().allMatch(g -> g >= 26 && g <= 35)) {
                cycle = "MONTHLY";
            } else if (gaps.stream().allMatch(g -> g >= 350 && g <= 380)) {
                cycle = "YEARLY";
            }
            LocalDate last = days.get(days.size() - 1);
            results.add(new AiServiceClient.Periodicity(s.key(), cycle, median, gaps.size(),
                    cycle == null ? 0 : gaps.size(), cycle == null ? 0 : 1,
                    cycle == null ? null : "YEARLY".equals(cycle) ? last.plusYears(1) : last.plusMonths(1)));
        }
        return results;
    }

    static final SubscriptionCandidateService.PeriodicityDetector FAKE = SubscriptionCandidateServiceTest::fakePeriodicity;

    private static SubscriptionCandidateService.Result run(List<Evidence> evidence, LocalDate today) {
        return SubscriptionCandidateService.compute(new ArrayList<>(evidence), NORMALIZED, today, FAKE);
    }

    private static final List<Evidence> EVIDENCE = List.of(
            csv("넷플릭스", "2026-07-03", "17000"),
            csv("넷플릭스", "2026-08-03", "17000"),
            csv("넷플릭스", "2026-09-03", "17000"),
            // 9월 결제는 메일 영수증에도 있다(같은 결제라 한 번으로 세야 함)
            mail("Netflix", Kind.PAID, "17000.00", "2026-09-03", "2026-10-03"),
            csv("KT통신요금", "2026-07-25", "55000"),
            csv("KT통신요금", "2026-08-25", "55000"),
            csv("스타벅스", "2026-07-12", "4500"),
            csv("스타벅스 강남점", "2026-07-12", "4500"),
            mail("Google One", Kind.SCHEDULED, "29000", null, "2026-10-02"));

    @Test
    void mergesEmailAndCsvUnderNormalizedNameAndCountsSamePaymentOnce() {
        Candidate netflix = find(run(EVIDENCE, TODAY), "Netflix");

        assertEquals(3, netflix.paymentCount());
        assertEquals(List.of(Source.EMAIL, Source.CSV), netflix.sources());
        assertEquals(List.of("넷플릭스", "Netflix"), netflix.rawNames());
        assertEquals(LocalDate.of(2026, 10, 3), netflix.nextBillingOn());
        assertFalse(netflix.nextBillingEstimated());
        assertEquals(99, netflix.confidence());
        assertEquals(Status.ACTIVE, netflix.status());
    }

    @Test
    void estimatesNextBillingFromLastPaymentWhenNoMail() {
        Candidate kt = find(run(EVIDENCE, TODAY), "KT");

        assertEquals(LocalDate.of(2026, 9, 25), kt.nextBillingOn());
        assertTrue(kt.nextBillingEstimated());
        assertTrue(kt.reasons().contains("같은 금액 반복"));
    }

    @Test
    void upcomingScheduledNoticeIsShownWithoutPaidAmount() {
        Candidate googleOne = find(run(EVIDENCE, TODAY), "Google One");

        assertEquals(new BigDecimal("29000"), googleOne.scheduledAmount());
        assertEquals(LocalDate.of(2026, 10, 2), googleOne.scheduledOn());
        assertNull(googleOne.amount());
        assertEquals(70, googleOne.confidence());
    }

    @Test
    void cancellationMailAfterLastPaymentEndsSubscription() {
        List<Evidence> evidence = new ArrayList<>(EVIDENCE);
        evidence.add(mail("Google One", Kind.CANCELLED, null, null, "2026-10-03"));

        Candidate cancelling = find(run(evidence, TODAY), "Google One");
        assertEquals(Status.CANCELLING, cancelling.status());
        assertEquals(LocalDate.of(2026, 10, 3), cancelling.cancelledOn());
        assertNull(cancelling.nextBillingOn());
        assertNull(cancelling.scheduledAmount());

        Candidate cancelled = find(run(evidence, LocalDate.of(2026, 10, 20)), "Google One");
        assertEquals(Status.CANCELLED, cancelled.status());
        // 해지된 구독은 이용 중인 구독 뒤에 온다
        List<Candidate> all = run(evidence, LocalDate.of(2026, 10, 20)).candidates();
        assertEquals("Google One", all.get(all.size() - 1).name());
    }

    @Test
    void paymentAfterCancellationMeansStillActive() {
        List<Evidence> evidence = List.of(
                mail("Netflix", Kind.CANCELLED, null, null, "2026-08-10"),
                csv("넷플릭스", "2026-09-03", "17000"));
        assertEquals(Status.ACTIVE, find(run(evidence, TODAY), "Netflix").status());
    }

    @Test
    void pastScheduledNoticeOrOneBeforeLastPaymentIsNotShown() {
        // iCloud 구독 시작 안내(9/9)와 같은 날 결제 영수증: 예고를 다시 보여주지 않는다
        List<Evidence> evidence = List.of(
                mail("iCloud", Kind.SCHEDULED, "1100", null, "2026-09-09"),
                mail("iCloud", Kind.PAID, "1100", "2026-09-09", "2026-10-10"));
        Candidate icloud = find(run(evidence, TODAY), "iCloud");
        assertNull(icloud.scheduledAmount());
        assertEquals(LocalDate.of(2026, 10, 10), icloud.nextBillingOn());
    }

    @Test
    void samePaymentUnderUnknownNameIsMergedIntoDictionaryService() {
        List<Evidence> evidence = List.of(
                mail("카카오톡 톡클라우드", Kind.PAID, "2900", "2026-08-10", null),
                mail("카카오톡 톡클라우드", Kind.PAID, "2900", "2026-09-10", null),
                mail("카카오 My", Kind.PAID, "2900", "2026-08-10", "2026-09-10"),
                mail("카카오 My", Kind.PAID, "2900", "2026-09-11", "2026-10-10"));
        SubscriptionCandidateService.Result result = run(evidence, TODAY);

        assertNull(find(result, "카카오 My"));
        Candidate talk = find(result, "카카오톡 톡클라우드");
        assertEquals(2, talk.paymentCount());
        assertTrue(talk.rawNames().contains("카카오 My"));
        assertEquals(LocalDate.of(2026, 10, 10), talk.nextBillingOn());
        SubscriptionCandidateService.NormalizationRow row = result.normalization().stream()
                .filter(r -> r.raw().equals("카카오 My")).findFirst().orElseThrow();
        assertEquals("카카오톡 톡클라우드", row.normalized());
        assertEquals("payment", row.method());
    }

    @Test
    void mergesWhenOnlySomePaymentsOverlapAndAppleChargesOneDayEarly() {
        // Apple 영수증은 10월 결제(10/9, 만료 24시간 전 갱신)만 결제로 잡혔고 첫 영수증은 예고로 분류됨,
        // 카카오 메일은 9/10·10/10 두 번 결제로 잡힘 → 10월 결제가 하루 차이로 겹치므로 합친다
        List<Evidence> evidence = List.of(
                mail("카카오톡 톡클라우드", Kind.SCHEDULED, "2900", null, "2026-09-09"),
                mail("카카오톡 톡클라우드", Kind.PAID, "2900", "2026-10-09", "2026-11-10"),
                mail("카카오 My", Kind.PAID, "2900", "2026-09-10", null),
                mail("카카오 My", Kind.PAID, "2900", "2026-10-10", null));
        SubscriptionCandidateService.Result result = run(evidence, LocalDate.of(2026, 10, 20));

        assertNull(find(result, "카카오 My"));
        Candidate talk = find(result, "카카오톡 톡클라우드");
        // 10/9와 10/10은 같은 결제로 한 번만 센다 → 9월·10월 두 건
        assertEquals(2, talk.paymentCount());
        assertEquals(LocalDate.of(2026, 11, 10), talk.nextBillingOn());
        assertFalse(talk.nextBillingEstimated());
    }

    private static String normalizedOf(SubscriptionCandidateService.Result result, String raw) {
        return result.normalization().stream().filter(r -> r.raw().equals(raw)).findFirst().orElseThrow().normalized();
    }

    @Test
    void doesNotMergeWhenAmountsDifferOrNoPaymentOverlaps() {
        List<Evidence> differentAmount = List.of(
                mail("카카오톡 톡클라우드", Kind.PAID, "2900", "2026-09-10", null),
                mail("카카오 My", Kind.PAID, "4900", "2026-09-10", null));
        assertEquals("카카오 My", normalizedOf(run(differentAmount, TODAY), "카카오 My"));

        List<Evidence> noOverlap = List.of(
                mail("카카오톡 톡클라우드", Kind.PAID, "2900", "2026-09-10", null),
                mail("카카오 My", Kind.PAID, "2900", "2026-09-20", "2026-10-20"));
        assertEquals("카카오 My", normalizedOf(run(noOverlap, TODAY), "카카오 My"));
    }

    private static final List<Evidence> BAEMIN_NO_AMOUNT = List.of(
            // "매달 배민클럽 이용료가 결제되었습니다" — 금액이 없는 영수증
            mail("배민클럽", Kind.PAID, null, "2026-07-12", null),
            mail("배민클럽", Kind.PAID, null, "2026-08-11", null),
            mail("배민클럽", Kind.PAID, null, "2026-09-12", null));

    @Test
    void monthlyReceiptsWithoutAmountAreStillCandidates() {
        Map<String, AiServiceClient.NormalizedName> normalized = Map.of(
                "배민클럽", dict("배민클럽", "배민클럽", "멤버십"));
        Candidate baemin = find(SubscriptionCandidateService.compute(BAEMIN_NO_AMOUNT, normalized, TODAY, FAKE), "배민클럽");

        assertNotNull(baemin);
        assertNull(baemin.amount());
        assertFalse(baemin.amountEdited());
        assertEquals(3, baemin.paymentCount());
        assertEquals("MONTHLY", baemin.cycle());
        assertTrue(baemin.reasons().contains("매월 결제 주기 (간격 약 31일, 2번 중 2번 일치)"));
        assertEquals(LocalDate.of(2026, 10, 12), baemin.nextBillingOn());
    }

    @Test
    void unknownServiceBilledOnSameDayEveryMonthBecomesCandidate() {
        // 사전에 없는 이름이라도 한 달 간격으로 같은 금액이 두 번 결제되면 후보(주기 40 + 같은 금액 10)
        List<Evidence> evidence = List.of(csv("동네헬스장", "2026-08-05", "50000"), csv("동네헬스장", "2026-09-05", "50000"));
        Candidate gym = find(SubscriptionCandidateService.compute(evidence, Map.of(), TODAY, FAKE), "동네헬스장");
        assertNotNull(gym);
        assertEquals(50, gym.confidence());
    }

    @Test
    void userEnteredAmountIsUsedAndMarked() {
        Map<String, AiServiceClient.NormalizedName> normalized = Map.of(
                "배민클럽", dict("배민클럽", "배민클럽", "멤버십"));
        Candidate baemin = find(SubscriptionCandidateService.compute(BAEMIN_NO_AMOUNT, normalized, TODAY,
                Map.of("배민클럽", new BigDecimal("3990")), Map.of(), FAKE), "배민클럽");

        assertEquals(new BigDecimal("3990"), baemin.amount());
        assertEquals("KRW", baemin.currency());
        assertTrue(baemin.amountEdited());
    }

    @Test
    void hiddenCandidateMovesToHiddenListUntilNewPaymentArrives() {
        // 9/25에 숨김 → KT의 마지막 결제(8/25)는 숨기기 전이라 숨김 목록으로
        SubscriptionCandidateService.Result hidden = SubscriptionCandidateService.compute(new ArrayList<>(EVIDENCE),
                NORMALIZED, TODAY, Map.of(), Map.of("KT", LocalDate.of(2026, 9, 25)), FAKE);
        assertNull(find(hidden, "KT"));
        assertEquals("KT", hidden.hidden().get(0).name());

        // 숨긴 뒤 10/25에 다시 결제 → 목록에 다시 나타난다
        List<Evidence> later = new ArrayList<>(EVIDENCE);
        later.add(csv("KT통신요금", "2026-10-25", "55000"));
        SubscriptionCandidateService.Result again = SubscriptionCandidateService.compute(later,
                NORMALIZED, LocalDate.of(2026, 10, 26), Map.of(), Map.of("KT", LocalDate.of(2026, 9, 25)), FAKE);
        assertNotNull(find(again, "KT"));
        assertTrue(again.hidden().isEmpty());
    }

    @Test
    void receiptsWithoutAmountAreNotMergedByDateAlone() {
        List<Evidence> evidence = List.of(
                mail("카카오톡 톡클라우드", Kind.PAID, "2900", "2026-09-10", null),
                mail("어떤서비스", Kind.PAID, null, "2026-09-10", null));
        assertEquals("어떤서비스", normalizedOf(run(evidence, TODAY), "어떤서비스"));
    }

    @Test
    void oneOffPurchasesAreNotCandidatesButAppearInNormalizationTable() {
        SubscriptionCandidateService.Result result = run(EVIDENCE, TODAY);

        assertNull(find(result, "스타벅스"));
        SubscriptionCandidateService.NormalizationRow row = result.normalization().stream()
                .filter(r -> r.raw().equals("스타벅스 강남점")).findFirst().orElseThrow();
        assertEquals("스타벅스", row.normalized());
        assertEquals("similarity", row.method());
    }

    @Test
    void periodicityIsAskedOnceWithDistinctPaymentDatesOfGroupsWithTwoOrMorePayments() {
        List<List<AiServiceClient.PaymentSeries>> calls = new ArrayList<>();
        SubscriptionCandidateService.compute(new ArrayList<>(EVIDENCE), NORMALIZED, TODAY, series -> {
            calls.add(series);
            return fakePeriodicity(series);
        });

        assertEquals(1, calls.size());
        Map<String, List<LocalDate>> byKey = new java.util.HashMap<>();
        calls.get(0).forEach(s -> byKey.put(s.key(), s.dates()));
        // 스타벅스는 같은 날 같은 금액 두 줄이라 한 번으로 세져 주기 판별 대상이 아니다. Google One은 결제 없음
        assertEquals(java.util.Set.of("Netflix", "KT"), byKey.keySet());
        // Netflix 9/3은 메일과 CSV에 모두 있지만 한 번만 보낸다
        assertEquals(List.of(LocalDate.of(2026, 9, 3), LocalDate.of(2026, 8, 3), LocalDate.of(2026, 7, 3)),
                byKey.get("Netflix"));
    }

    @Test
    void regularIntervalWithChangingAmountsIsNotEnoughForUnknownMerchant() {
        // 사전에 없는 가게에 한 달 간격으로 갔지만 금액이 매번 다르면 구독으로 보지 않는다(주기 20점만)
        List<Evidence> evidence = List.of(csv("동네마트", "2026-07-10", "32000"), csv("동네마트", "2026-08-10", "18500"),
                csv("동네마트", "2026-09-09", "41200"));
        SubscriptionCandidateService.Result result = SubscriptionCandidateService.compute(evidence, Map.of(), TODAY, FAKE);
        assertNull(find(result, "동네마트"));
    }

    @Test
    void yearlyCycleMovesNextBillingByYearAndSplitsAmountIntoMonths() {
        List<Evidence> evidence = List.of(csv("어도비", "2024-09-15", "120000"), csv("어도비", "2025-09-15", "120000"));
        Candidate adobe = find(SubscriptionCandidateService.compute(evidence, Map.of(), TODAY, FAKE), "어도비");

        assertEquals("YEARLY", adobe.cycle());
        // 예측한 2026-09-15가 이미 지나 1년 미룬다
        assertEquals(LocalDate.of(2027, 9, 15), adobe.nextBillingOn());
        assertTrue(adobe.nextBillingEstimated());
        assertEquals(new BigDecimal("10000"), adobe.monthlyAmount());
        assertEquals(50, adobe.confidence());
    }

    @Test
    void paymentsListCountsSamePaymentOnceNewestFirst() {
        Candidate netflix = find(run(EVIDENCE, TODAY), "Netflix");
        assertEquals(3, netflix.payments().size());
        assertEquals(LocalDate.of(2026, 9, 3), netflix.payments().get(0).date());
        assertEquals("MONTHLY", netflix.cycle());
        assertEquals(new BigDecimal("17000.00"), netflix.monthlyAmount().setScale(2));
    }

    @Test
    void renewalReceiptThenCancellationMailShowsCancelledWithPaidAmount() {
        // 디즈니+: 9/2 정기 결제 확인(9,900원, 다음 결제 10/2) → 9/29 해지 메일(10/2에 이용 종료)
        Map<String, AiServiceClient.NormalizedName> normalized = Map.of("Disney+", dict("Disney+", "Disney+", "영상"));
        List<Evidence> evidence = List.of(
                mail("Disney+", Kind.PAID, "9900", "2026-09-02", "2026-10-02"),
                mail("Disney+", Kind.CANCELLED, null, null, "2026-10-02"));
        Candidate disney = find(SubscriptionCandidateService.compute(evidence, normalized, LocalDate.of(2026, 10, 27), FAKE),
                "Disney+");

        assertEquals(Status.CANCELLED, disney.status());
        assertEquals(LocalDate.of(2026, 10, 2), disney.cancelledOn());
        assertEquals(new BigDecimal("9900"), disney.amount());
        assertNull(disney.nextBillingOn());
    }

    private static AiServiceClient.NormalizedName store(String raw) {
        return new AiServiceClient.NormalizedName(raw, "App Store", "앱마켓", false, "dictionary");
    }

    private static final Map<String, AiServiceClient.NormalizedName> WITH_STORE = Map.of(
            "카카오톡 톡클라우드", dict("카카오톡 톡클라우드", "카카오톡 톡클라우드", "클라우드"),
            "Apple Music", dict("Apple Music", "Apple Music", "음악"),
            "동네헬스장", new AiServiceClient.NormalizedName("동네헬스장", "동네헬스장", null, false, "cleaned"),
            "App Store", store("App Store"));

    // 첫 결제는 Apple 영수증(톡클라우드), 다음 달부터는 카카오페이 영수증("App Store & Apple Music: 구입 항목")
    private static final List<Evidence> APPLE_THEN_KAKAOPAY = List.of(
            mail("카카오톡 톡클라우드", Kind.PAID, "2900", "2026-09-09", null),
            mail("App Store", Kind.PAID, "2900", "2026-10-09", null),
            mail("App Store", Kind.PAID, "2900", "2026-11-09", null));

    @Test
    void appStorePaymentsContinuingTheOnlySameAmountSubscriptionAreMergedIntoIt() {
        SubscriptionCandidateService.Result result = SubscriptionCandidateService.compute(
                new ArrayList<>(APPLE_THEN_KAKAOPAY), WITH_STORE, LocalDate.of(2026, 11, 20), FAKE);

        assertNull(find(result, "App Store"));
        Candidate talk = find(result, "카카오톡 톡클라우드");
        assertEquals(3, talk.paymentCount());
        assertEquals("클라우드", talk.category());
        assertEquals("MONTHLY", talk.cycle());
        assertTrue(talk.reasons().contains("앱마켓(App Store·Google Play) 결제를 같은 금액·주기의 이 구독으로 연결"));
        assertEquals("payment", result.normalization().stream().filter(r -> r.raw().equals("App Store"))
                .findFirst().orElseThrow().method());
    }

    @Test
    void appStorePaymentsStayUnknownWhenTwoSubscriptionsCouldMatch() {
        // 같은 금액(2,900원)·같은 주기의 사전 구독이 둘이면 어느 쪽인지 알 수 없어 합치지 않는다
        List<Evidence> evidence = new ArrayList<>(APPLE_THEN_KAKAOPAY);
        evidence.add(mail("Apple Music", Kind.PAID, "2900", "2026-09-08", null));
        SubscriptionCandidateService.Result result = SubscriptionCandidateService.compute(
                evidence, WITH_STORE, LocalDate.of(2026, 11, 20), FAKE);

        Candidate store = find(result, "App Store");
        assertNotNull(store);
        assertEquals("앱마켓", store.category());
        assertEquals(1, find(result, "카카오톡 톡클라우드").paymentCount());
    }

    @Test
    void appStorePaymentsWithDifferentAmountOrNoMonthlyChainAreNotMerged() {
        List<Evidence> otherAmount = List.of(
                mail("카카오톡 톡클라우드", Kind.PAID, "2900", "2026-09-09", null),
                mail("App Store", Kind.PAID, "4400", "2026-10-09", null),
                mail("App Store", Kind.PAID, "4400", "2026-11-09", null));
        assertNotNull(find(SubscriptionCandidateService.compute(otherAmount, WITH_STORE, LocalDate.of(2026, 11, 20), FAKE),
                "App Store"));

        // 석 달 넘게 끊겼다가 같은 금액이 다시 나오면 이어진 구독으로 보지 않는다
        List<Evidence> gap = List.of(
                mail("카카오톡 톡클라우드", Kind.PAID, "2900", "2026-05-09", null),
                mail("App Store", Kind.PAID, "2900", "2026-10-09", null),
                mail("App Store", Kind.PAID, "2900", "2026-11-09", null));
        assertNotNull(find(SubscriptionCandidateService.compute(gap, WITH_STORE, LocalDate.of(2026, 11, 20), FAKE),
                "App Store"));
    }

    @Test
    void unknownLocalMerchantIsNotChainedLikeAppStore() {
        // 사전에 없는 가게는 날짜가 이어져도 구독에 합치지 않는다(해지한 구독과 같은 금액의 다른 결제)
        List<Evidence> evidence = List.of(
                mail("카카오톡 톡클라우드", Kind.PAID, "2900", "2026-09-09", null),
                csv("동네헬스장", "2026-10-09", "2900"),
                csv("동네헬스장", "2026-11-09", "2900"));
        SubscriptionCandidateService.Result result = SubscriptionCandidateService.compute(
                evidence, WITH_STORE, LocalDate.of(2026, 11, 20), FAKE);
        assertEquals("동네헬스장", normalizedOf(result, "동네헬스장"));
    }

    @Test
    void appStorePaymentsOfDifferentAppsOnSameDayAreLinkedByAmount() {
        // 9월은 Apple 영수증(iCloud 1,100원, 톡클라우드 2,900원), 10/9에는 카카오페이 App Store 결제 두 건이 같은 날 왔다
        Map<String, AiServiceClient.NormalizedName> normalized = new java.util.HashMap<>(WITH_STORE);
        normalized.put("iCloud", dict("iCloud", "iCloud", "클라우드"));
        List<Evidence> evidence = List.of(
                mail("iCloud", Kind.PAID, "1100", "2026-09-09", null),
                mail("카카오톡 톡클라우드", Kind.PAID, "2900", "2026-09-09", null),
                mail("App Store", Kind.PAID, "1100", "2026-10-09", null),
                mail("App Store", Kind.PAID, "2900", "2026-10-09", null));
        SubscriptionCandidateService.Result result = SubscriptionCandidateService.compute(
                new ArrayList<>(evidence), normalized, LocalDate.of(2026, 10, 27), FAKE);

        assertNull(find(result, "App Store"));
        assertEquals(2, find(result, "iCloud").paymentCount());
        assertEquals(2, find(result, "카카오톡 톡클라우드").paymentCount());
        assertEquals("iCloud, 카카오톡 톡클라우드", normalizedOf(result, "App Store"));
    }

    @Test
    void userAssignedAppStoreAmountJoinsChosenServiceAndOtherAmountsStayUnknown() {
        Map<String, AiServiceClient.NormalizedName> normalized = new java.util.HashMap<>(WITH_STORE);
        normalized.put("iCloud", dict("iCloud", "iCloud", "클라우드"));
        normalized.put("아이클라우드", dict("아이클라우드", "iCloud", "클라우드"));
        List<Evidence> evidence = List.of(
                mail("App Store", Kind.PAID, "1100", "2026-10-09", null),
                mail("App Store", Kind.PAID, "2900", "2026-10-09", null));
        // 1,100원만 '아이클라우드'로 지정(정규화하면 iCloud)
        List<SubscriptionCandidateService.UserMapping> mappings = List.of(
                new SubscriptionCandidateService.UserMapping("App Store", new BigDecimal("1100"), "아이클라우드"));
        SubscriptionCandidateService.Result result = SubscriptionCandidateService.compute(new ArrayList<>(evidence),
                normalized, LocalDate.of(2026, 10, 27), Map.of(), Map.of(), mappings, FAKE);

        Candidate icloud = find(result, "iCloud");
        assertNotNull(icloud);
        assertEquals("클라우드", icloud.category());
        assertEquals(new BigDecimal("1100"), icloud.amount());
        assertTrue(icloud.reasons().contains("사용자가 직접 지정한 서비스"));
        assertTrue(icloud.known());
        // 2,900원은 지정하지 않아 App Store로 남는다
        assertEquals("iCloud, App Store", normalizedOf(result, "App Store"));
        assertEquals("user", result.normalization().stream().filter(r -> r.raw().equals("App Store"))
                .findFirst().orElseThrow().method());
        assertEquals(mappings, result.mappings());
    }

    @Test
    void userAssignedUnknownMerchantBecomesCandidateEvenWithOnePayment() {
        List<Evidence> evidence = List.of(csv("동네헬스장", "2026-10-05", "50000"));
        // 결제 한 번뿐이라 자동으로는 후보가 아니다
        assertNull(find(SubscriptionCandidateService.compute(evidence, Map.of(), TODAY, FAKE), "동네헬스장"));

        List<SubscriptionCandidateService.UserMapping> mappings = List.of(
                new SubscriptionCandidateService.UserMapping("동네헬스장", null, "헬스장 회원권"));
        SubscriptionCandidateService.Result result = SubscriptionCandidateService.compute(new ArrayList<>(evidence),
                Map.of(), TODAY, Map.of(), Map.of(), mappings, FAKE);
        Candidate gym = find(result, "헬스장 회원권");
        assertNotNull(gym);
        assertEquals(40, gym.confidence());
        assertEquals(List.of("동네헬스장"), gym.rawNames());
        // 사용자가 확인했으므로 이상결제 탐지에서 '처음 보는 정기결제'로 보지 않는다
        assertTrue(gym.known());
    }

    @Test
    void appStoreGroupWithDifferentAppsIsShownAsUnknownCandidate() {
        // 두 앱(1,100원·2,900원)이 매달 App Store로 결제됨, 맞는 사전 구독은 없음 → '서비스 미확인' 후보로 보여야 지정할 수 있다
        List<Evidence> evidence = List.of(
                mail("App Store", Kind.PAID, "1100", "2026-09-09", null), mail("App Store", Kind.PAID, "2900", "2026-09-09", null),
                mail("App Store", Kind.PAID, "1100", "2026-10-09", null), mail("App Store", Kind.PAID, "2900", "2026-10-09", null));
        Candidate store = find(SubscriptionCandidateService.compute(new ArrayList<>(evidence), WITH_STORE,
                LocalDate.of(2026, 10, 27), FAKE), "App Store");
        assertNotNull(store);
        assertEquals("앱마켓", store.category());
        assertFalse(store.known());
    }

    private static SubscriptionCandidateService.Result runWith(List<Evidence> evidence,
                                                              Map<String, SubscriptionCandidateService.Registration> registrations,
                                                              Map<String, String> usage) {
        return SubscriptionCandidateService.compute(new ArrayList<>(evidence), NORMALIZED, TODAY, Map.of(), Map.of(),
                List.of(), registrations, usage, FAKE);
    }

    @Test
    void nextOccurrenceCountsFromAnchorWithoutDriftingAtMonthEnd() {
        LocalDate anchor = LocalDate.of(2026, 1, 31);
        assertEquals(LocalDate.of(2026, 2, 28), SubscriptionCandidateService.nextOccurrence(anchor, "MONTHLY", LocalDate.of(2026, 2, 15)));
        // 2월 28일 뒤에도 31일로 돌아온다(30일로 밀리지 않음)
        assertEquals(LocalDate.of(2026, 3, 31), SubscriptionCandidateService.nextOccurrence(anchor, "MONTHLY", LocalDate.of(2026, 3, 10)));
        assertEquals(LocalDate.of(2026, 9, 22), SubscriptionCandidateService.nextOccurrence(LocalDate.of(2026, 9, 1), "WEEKLY", TODAY));
        assertEquals(LocalDate.of(2027, 3, 5), SubscriptionCandidateService.nextOccurrence(LocalDate.of(2025, 3, 5), "YEARLY", TODAY));
        // 기준일이 미래면 그날이 첫 결제
        assertEquals(LocalDate.of(2026, 10, 1), SubscriptionCandidateService.nextOccurrence(LocalDate.of(2026, 10, 1), "MONTHLY", TODAY));
    }

    @Test
    void registrationWithoutPaymentsBecomesCandidate() {
        var gym = new SubscriptionCandidateService.Registration("동네헬스장", new BigDecimal("50000"), "MONTHLY",
                LocalDate.of(2026, 1, 31), "기타");
        Candidate c = find(runWith(List.of(), Map.of("동네헬스장", gym), Map.of()), "동네헬스장");

        assertNotNull(c);
        assertEquals(99, c.confidence());
        assertEquals(new BigDecimal("50000"), c.amount());
        assertTrue(c.amountEdited());
        assertEquals("KRW", c.currency());
        assertEquals("MONTHLY", c.cycle());
        assertEquals(new BigDecimal("50000"), c.monthlyAmount());
        assertEquals(LocalDate.of(2026, 9, 30), c.nextBillingOn());
        assertFalse(c.nextBillingEstimated());
        assertEquals(0, c.paymentCount());
        assertEquals("기타", c.category());
        assertTrue(c.known());
        assertEquals(gym, c.registration());
        assertTrue(c.reasons().contains("직접 등록한 구독 (매월)"));
    }

    @Test
    void registrationMergesIntoDetectedSubscriptionByNormalizedName() {
        List<Evidence> evidence = List.of(csv("넷플릭스", "2026-08-03", "13500"), csv("넷플릭스", "2026-09-03", "13500"));
        // 한글 이름으로 등록해도 정규화하면 감지된 Netflix와 같은 구독이다
        var netflix = new SubscriptionCandidateService.Registration("넷플릭스", new BigDecimal("17000"), "MONTHLY",
                LocalDate.of(2026, 9, 15), null);
        SubscriptionCandidateService.Result result = runWith(evidence, Map.of("넷플릭스", netflix), Map.of("Netflix", "RARELY"));

        assertEquals(1, result.candidates().stream().filter(c -> c.name().equals("Netflix")).count());
        Candidate c = find(result, "Netflix");
        assertEquals(new BigDecimal("17000"), c.amount());
        assertEquals(2, c.paymentCount());
        assertEquals("영상", c.category());
        // 등록한 기준일(9/15)이 지났으므로 다음 달 15일
        assertEquals(LocalDate.of(2026, 10, 15), c.nextBillingOn());
        assertEquals(99, c.confidence());
        assertEquals("RARELY", c.usage());
    }
}
