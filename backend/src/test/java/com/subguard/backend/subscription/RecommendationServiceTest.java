package com.subguard.backend.subscription;

import com.subguard.backend.subscription.SubscriptionCandidateService.Candidate;
import com.subguard.backend.subscription.SubscriptionCandidateService.Registration;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RecommendationServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 17);

    private static Registration reg(String name, String amount, String category) {
        return new Registration(name, new BigDecimal(amount), "MONTHLY", LocalDate.of(2026, 10, 5), category);
    }

    // 직접 등록으로 구독 후보를 만든다(카테고리·금액을 정하기 쉬움)
    private static List<Candidate> candidates(Map<String, String> usage) {
        Map<String, Registration> registrations = new LinkedHashMap<>();
        for (Registration r : List.of(reg("YouTube Premium", "14900", "영상"), reg("Netflix", "17000", "영상"),
                reg("YouTube Music", "11990", "음악"), reg("Spotify", "10900", "음악"),
                reg("Google One", "2400", "클라우드"), reg("KT", "55000", "통신"), reg("SK텔레콤", "45000", "통신"))) {
            registrations.put(r.name(), r);
        }
        return SubscriptionCandidateService.compute(new ArrayList<>(), Map.of(), TODAY, Map.of(), Map.of(), List.of(),
                registrations, usage, SubscriptionCandidateServiceTest.FAKE).candidates();
    }

    @Test
    void recommendsRarelyUsedIncludedAndSameCategory() {
        List<RecommendationService.Recommendation> recs = RecommendationService.compute(
                candidates(Map.of("Netflix", "RARELY", "Spotify", "OFTEN")), Map.of());

        assertEquals(List.of("RARELY_USED", "INCLUDED", "SAME_CATEGORY", "SAME_CATEGORY"),
                recs.stream().map(RecommendationService.Recommendation::type).toList());

        RecommendationService.Recommendation rarely = recs.get(0);
        assertEquals("거의 안 쓰는 구독 · Netflix", rarely.title());
        assertEquals(new BigDecimal("17000"), rarely.monthlySaving());
        assertEquals("https://www.netflix.com/cancelplan", rarely.services().get(0).cancelUrl());

        // YouTube Premium에 YouTube Music이 포함되어 있다
        RecommendationService.Recommendation included = recs.get(1);
        assertEquals("YouTube Music", included.services().get(0).name());
        assertEquals(new BigDecimal("11990"), included.monthlySaving());

        // 영상 2개, 자주 쓴다는 표시 없음 → 가장 비싼 하나(17,000)를 남긴다고 보고 최소 14,900원
        RecommendationService.Recommendation video = recs.get(2);
        assertEquals("같은 종류 구독 2개 · 영상", video.title());
        assertEquals(new BigDecimal("14900"), video.monthlySaving());
        assertTrue(video.detail().contains("월 최소 14,900원"));

        // 음악 2개 중 Spotify를 자주 씀 → YouTube Music만큼
        RecommendationService.Recommendation music = recs.get(3);
        assertEquals(new BigDecimal("11990"), music.monthlySaving());
        assertTrue(music.detail().contains("자주 쓰는 구독만 남기면"));
        RecommendationService.Target spotify = music.services().stream()
                .filter(t -> t.name().equals("Spotify")).findFirst().orElseThrow();
        assertEquals("OFTEN", spotify.usage());
        assertNotNull(spotify.cancelUrl());
    }

    @Test
    void skipsCategoriesWhereEverythingIsUsedOftenAndBenefitCategories() {
        List<RecommendationService.Recommendation> recs = RecommendationService.compute(
                candidates(Map.of("Netflix", "OFTEN", "YouTube Premium", "OFTEN")), Map.of());

        // 영상은 둘 다 자주 쓰므로 추천하지 않고, 통신(KT·SK텔레콤)은 겹침 카테고리가 아니다
        assertTrue(recs.stream().noneMatch(r -> r.title().endsWith("· 영상")));
        assertTrue(recs.stream().noneMatch(r -> r.title().endsWith("· 통신")));
        assertTrue(recs.stream().noneMatch(r -> r.type().equals("RARELY_USED")));
    }

    @Test
    void storeLinksAreUsedForAppStorePaidSubscriptions() {
        assertEquals("https://support.apple.com/ko-kr/118428", CancelLinks.of("Apple Music", List.of()));
        assertEquals("https://support.apple.com/ko-kr/118428", CancelLinks.of("카카오톡 톡클라우드", List.of("App Store")));
        assertEquals("https://play.google.com/store/account/subscriptions", CancelLinks.of("어떤 앱", List.of("Google Play")));
        assertNull(CancelLinks.of("멜론", List.of("멜론")));
    }
}
