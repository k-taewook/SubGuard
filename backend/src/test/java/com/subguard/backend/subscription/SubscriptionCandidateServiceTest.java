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

    private static SubscriptionCandidateService.Result run(List<Evidence> evidence, LocalDate today) {
        return SubscriptionCandidateService.compute(new ArrayList<>(evidence), NORMALIZED, today);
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
        Candidate baemin = find(SubscriptionCandidateService.compute(BAEMIN_NO_AMOUNT, normalized, TODAY), "배민클럽");

        assertNotNull(baemin);
        assertNull(baemin.amount());
        assertFalse(baemin.amountEdited());
        assertEquals(3, baemin.paymentCount());
        assertTrue(baemin.reasons().contains("매달 같은 날(±1일) 결제"));
        assertEquals(LocalDate.of(2026, 10, 12), baemin.nextBillingOn());
    }

    @Test
    void unknownServiceBilledOnSameDayEveryMonthBecomesCandidate() {
        // 사전에 없는 이름이라도 2개월 연속 같은 날 결제면 후보(20 + 20)
        List<Evidence> evidence = List.of(csv("동네헬스장", "2026-08-05", "50000"), csv("동네헬스장", "2026-09-05", "50000"));
        Candidate gym = find(SubscriptionCandidateService.compute(evidence, Map.of(), TODAY), "동네헬스장");
        assertNotNull(gym);
        assertEquals(50, gym.confidence());
    }

    @Test
    void userEnteredAmountIsUsedAndMarked() {
        Map<String, AiServiceClient.NormalizedName> normalized = Map.of(
                "배민클럽", dict("배민클럽", "배민클럽", "멤버십"));
        Candidate baemin = find(SubscriptionCandidateService.compute(BAEMIN_NO_AMOUNT, normalized, TODAY,
                Map.of("배민클럽", new BigDecimal("3990"))), "배민클럽");

        assertEquals(new BigDecimal("3990"), baemin.amount());
        assertEquals("KRW", baemin.currency());
        assertTrue(baemin.amountEdited());
    }

    @Test
    void hiddenCandidateMovesToHiddenListUntilNewPaymentArrives() {
        // 9/25에 숨김 → KT의 마지막 결제(8/25)는 숨기기 전이라 숨김 목록으로
        SubscriptionCandidateService.Result hidden = SubscriptionCandidateService.compute(new ArrayList<>(EVIDENCE),
                NORMALIZED, TODAY, Map.of(), Map.of("KT", LocalDate.of(2026, 9, 25)));
        assertNull(find(hidden, "KT"));
        assertEquals("KT", hidden.hidden().get(0).name());

        // 숨긴 뒤 10/25에 다시 결제 → 목록에 다시 나타난다
        List<Evidence> later = new ArrayList<>(EVIDENCE);
        later.add(csv("KT통신요금", "2026-10-25", "55000"));
        SubscriptionCandidateService.Result again = SubscriptionCandidateService.compute(later,
                NORMALIZED, LocalDate.of(2026, 10, 26), Map.of(), Map.of("KT", LocalDate.of(2026, 9, 25)));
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
}
