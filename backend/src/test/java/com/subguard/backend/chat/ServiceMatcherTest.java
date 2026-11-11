package com.subguard.backend.chat;

import com.subguard.backend.chat.ServiceMatcher.MatchResult;
import com.subguard.backend.chat.ServiceMatcher.Nearest;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

// SQL로 찾은 가까운 별칭들을 서비스별로 묶어 기준값(0.4)으로 판정하는 부분과 벡터 글 변환을 확인한다
class ServiceMatcherTest {

    @Test
    void matchesWhenClosestIsWithinThresholdAndKeepsOneRowPerService() {
        MatchResult r = ServiceMatcher.decide("넷플", List.of(
                new Nearest("Netflix", "영상", "넷플릭스", true, 0.324),
                new Nearest("Netflix", "영상", "Netflix", true, 0.41),
                new Nearest("쿠팡플레이", "영상", "쿠팡플레이", true, 0.428)));

        assertThat(r.matched()).isEqualTo("Netflix");
        assertThat(r.subscription()).isTrue();
        assertThat(r.distance()).isEqualTo(0.324);
        assertThat(r.nearest()).extracting(Nearest::name).containsExactly("Netflix", "쿠팡플레이");
    }

    @Test
    void noMatchAboveThreshold() {
        MatchResult r = ServiceMatcher.decide("동네헬스장", List.of(
                new Nearest("편의점", "구독 아님", "편의점", false, 0.443)));

        assertThat(r.matched()).isNull();
        assertThat(r.subscription()).isNull();
        assertThat(r.distance()).isEqualTo(0.443);
    }

    @Test
    void nonSubscriptionMerchantIsReportedAsSuch() {
        MatchResult r = ServiceMatcher.decide("스타벅스 강남점", List.of(
                new Nearest("스타벅스", "구독 아님", "스타벅스", false, 0.186),
                new Nearest("Bugs", "음악", "벅스", true, 0.310)));

        assertThat(r.matched()).isEqualTo("스타벅스");
        assertThat(r.subscription()).isFalse();
    }

    @Test
    void vectorTextHasNoSpaces() {
        assertThat(ServiceMatcher.toVector(new float[]{0.1f, -0.25f})).isEqualTo("[0.1,-0.25]");
    }

    @Test
    void seedAliasesAreUnique() {
        Set<String> seen = new HashSet<>();
        for (ServiceCatalog.Entry e : ServiceCatalog.SEED) {
            for (String alias : e.aliases()) {
                assertThat(seen.add(alias)).as("별칭 중복: %s", alias).isTrue();
            }
        }
    }
}
