package com.subguard.backend.chat;

import com.subguard.backend.ai.AiServiceUnavailableException;
import com.subguard.backend.domain.User;
import com.subguard.backend.subscription.DashboardService;
import com.subguard.backend.subscription.RecommendationService;
import com.subguard.backend.subscription.RecommendationService.Recommendation;
import com.subguard.backend.subscription.RecommendationService.Target;
import com.subguard.backend.subscription.SpendingService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;

import java.math.BigDecimal;
import java.net.ConnectException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// 조회 도구가 서버가 넣은 사용자(ToolContext)의 데이터만 글로 정리해 돌려주는지 확인한다
class SubscriptionToolsTest {

    private final SpendingService spending = mock(SpendingService.class);
    private final RecommendationService recommendations = mock(RecommendationService.class);
    private final SubscriptionTools tools = new SubscriptionTools(spending, recommendations, mock(DashboardService.class));
    private final User user = new User();
    private final ToolContext context = new ToolContext(SubscriptionTools.context(user,
            List.of(ChatTestData.candidate("Netflix", "영상", "13500", null))));

    @Test
    void paymentHistoryListsPaymentsTotalAndFirstPayment() {
        assertThat(tools.getPaymentHistory("넷플릭스 ", context)).startsWith("'넷플릭스 ' 구독을 찾지 못했다. 내 구독: Netflix");
        assertThat(tools.getPaymentHistory("netflix", context))
                .contains("Netflix 결제 2회, 합계 27,000원, 첫 결제 2026-10-03")
                .contains("- 2026-11-03 13,500원 (CSV)")
                .contains("- 2026-10-03 13,500원 (CSV)");
    }

    @Test
    void recommendationsIncludeSavingAndCancelPage() {
        when(recommendations.recommendations(user)).thenReturn(List.of(new Recommendation("RARELY_USED",
                "거의 안 쓰는 구독", "이용 빈도를 '거의 안 씀'으로 표시했어요",
                List.of(new Target("Netflix", "영상", new BigDecimal("13500"), "RARELY", "https://www.netflix.com/cancelplan")),
                new BigDecimal("13500"))));

        assertThat(tools.getCancelRecommendations(context))
                .contains("[거의 안 씀] 거의 안 쓰는 구독")
                .contains("월 13,500원 절약 가능")
                .contains("Netflix 월 13,500원, 해지 페이지 https://www.netflix.com/cancelplan");
    }

    @Test
    void aiServiceDownBecomesMessageForModel() {
        when(spending.spending(user)).thenThrow(new AiServiceUnavailableException(new ConnectException()));

        assertThat(tools.getSpendingTrend(context)).isEqualTo(SubscriptionTools.UNAVAILABLE);
    }
}
