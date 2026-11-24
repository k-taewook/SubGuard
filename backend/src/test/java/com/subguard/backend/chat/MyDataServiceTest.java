package com.subguard.backend.chat;

import com.subguard.backend.ai.AiServiceClient;
import com.subguard.backend.subscription.DashboardService.Summary;
import com.subguard.backend.subscription.DashboardService.Upcoming;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// 프롬프트의 {myData}에 들어가는 글: 대시보드 숫자, 구독 목록(직접 등록·이용 빈도 포함), 다가오는 결제, 이상결제 알림
class MyDataServiceTest {

    @Test
    void describesSummaryCandidatesUpcomingAndAlerts() {
        LocalDate next = LocalDate.of(2026, 12, 3);
        Summary summary = new Summary(YearMonth.of(2026, 11), new BigDecimal("13500"), new BigDecimal("15300"),
                new BigDecimal("28800"), new BigDecimal("27000"), new BigDecimal("1800"), 6.7, Map.of(), Map.of(),
                Map.of(), null, 0, 2, 0, new BigDecimal("28800"),
                List.of(new Upcoming("Netflix", next, new BigDecimal("13500"), "KRW", true, "MONTHLY")),
                List.of(),
                List.of(new AiServiceClient.Alert("Netflix", "PRICE_INCREASE", "MEDIUM", next, "가격 인상", "",
                        new BigDecimal("17000"), new BigDecimal("13500"), "KRW")),
                List.of(), 1);

        String text = MyDataService.describe(List.of(
                ChatTestData.candidate("Netflix", "영상", "13500", "OFTEN"),
                ChatTestData.candidate("Wavve", "영상", "15300", "RARELY")), summary);

        assertThat(text)
                .contains("이번 달 구독 지출 예상: 28,800원 (결제 완료 13,500원, 남은 결제 예정 15,300원)")
                .contains("해지 추천 1건")
                .contains("- Netflix (영상): 이용 중, 13,500원, 매월, 마지막 결제 2026-11-03, 다음 결제 2026-12-03(추정), 이용 빈도 자주 씀")
                .contains("이용 빈도 거의 안 씀")
                .contains("- 2026-12-03 Netflix 13,500원")
                .contains("- Netflix: 가격 인상");
    }

    @Test
    void saysSoWhenNoSubscriptionsFound() {
        Summary empty = new Summary(YearMonth.of(2026, 11), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, null, Map.of(), Map.of(), Map.of(), null, 0, 0, 0, BigDecimal.ZERO,
                List.of(), List.of(), List.of(), List.of(), 0);

        assertThat(MyDataService.describe(List.of(), empty)).contains("찾은 구독 없음").doesNotContain("해지 추천");
    }
}
