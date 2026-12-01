package com.subguard.backend.chat;

import com.subguard.backend.ai.AiServiceUnavailableException;
import com.subguard.backend.domain.User;
import com.subguard.backend.subscription.DashboardService;
import com.subguard.backend.subscription.DashboardService.ChangeItem;
import com.subguard.backend.subscription.RecommendationService;
import com.subguard.backend.subscription.RecommendationService.Recommendation;
import com.subguard.backend.subscription.RecommendationService.Target;
import com.subguard.backend.subscription.SpendingService;
import com.subguard.backend.subscription.SpendingService.CategoryTotal;
import com.subguard.backend.subscription.SpendingService.MonthTotal;
import com.subguard.backend.subscription.SubscriptionCandidateService.Cancellation;
import com.subguard.backend.subscription.SubscriptionCandidateService.Candidate;
import com.subguard.backend.subscription.SubscriptionCandidateService.Payment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

// 챗봇 Tool Calling(Spring AI 수업 11/25): 프롬프트에 늘 넣는 요약([구독 데이터])에 없는 자세한 내용을 AI가 필요할 때만 불러 본다.
// 모두 조회 전용이고(등록·변경·숨김은 확인 카드를 거친다), 누구의 데이터인지는 AI가 고를 수 없게 서버가 ToolContext로 넣는다
@Component
public class SubscriptionTools {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionTools.class);

    // ToolContext 키: 로그인한 사용자와 이번 질문에서 이미 계산한 구독 후보(같은 계산을 다시 하지 않으려고)
    static final String USER = "user";
    static final String CANDIDATES = "candidates";

    static final String UNAVAILABLE = "구독 데이터를 불러오지 못했다(ai-service가 꺼져 있음).";

    private static final Map<String, String> RECOMMENDATION = Map.of(
            "RARELY_USED", "거의 안 씀", "INCLUDED", "다른 구독에 포함", "SAME_CATEGORY", "같은 종류 여러 개");
    private static final Map<String, String> CHANGE = Map.of(
            "CANCELLED", "해지", "NEW", "새 구독", "RESUMED", "지난달 결제 없음", "NOT_YET", "이번 달 결제 아직 없음",
            "CHANGED", "금액 변경");

    private final SpendingService spendingService;
    private final RecommendationService recommendationService;
    private final DashboardService dashboardService;

    public SubscriptionTools(SpendingService spendingService, RecommendationService recommendationService,
                             DashboardService dashboardService) {
        this.spendingService = spendingService;
        this.recommendationService = recommendationService;
        this.dashboardService = dashboardService;
    }

    static Map<String, Object> context(User user, List<Candidate> candidates) {
        return Map.of(USER, user, CANDIDATES, candidates);
    }

    @Tool(description = "구독 서비스 하나의 결제 내역 전체(날짜·금액·어디서 찾았는지), 결제 횟수와 합계, 첫 결제일, 해지 메일을 알려 준다. "
            + "'넷플릭스 언제부터 썼어?', '유튜브 지금까지 얼마 냈어?' 같은 질문에 쓴다.")
    public String getPaymentHistory(
            @ToolParam(description = "서비스 이름. [구독 데이터]의 구독 목록에 있는 이름을 그대로 쓴다(예: Netflix)") String serviceName,
            ToolContext toolContext) {
        log.info("챗봇 도구 호출: getPaymentHistory");
        @SuppressWarnings("unchecked")
        List<Candidate> candidates = (List<Candidate>) toolContext.getContext().get(CANDIDATES);
        Candidate c = CommandService.find(candidates, serviceName).orElse(null);
        if (c == null) {
            return "'" + serviceName + "' 구독을 찾지 못했다. 내 구독: "
                    + String.join(", ", candidates.stream().map(Candidate::name).toList());
        }
        List<Payment> paid = c.payments().stream().filter(p -> p.date() != null).toList();
        StringBuilder sb = new StringBuilder(c.name()).append(" 결제 ").append(paid.size()).append("회");
        // 합계는 한 통화로만 낸 경우에만(원화와 달러를 그냥 더하지 않는다)
        if (paid.stream().map(Payment::currency).distinct().count() == 1) {
            BigDecimal total = paid.stream().map(Payment::amount).filter(Objects::nonNull)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            if (total.signum() > 0) sb.append(", 합계 ").append(MyDataService.money(total, paid.get(0).currency()));
        }
        if (!paid.isEmpty()) {
            sb.append(", 첫 결제 ").append(paid.get(paid.size() - 1).date());
        }
        sb.append('\n');
        for (Payment p : paid) {
            sb.append("- ").append(p.date()).append(' ').append(MyDataService.money(p.amount(), p.currency()))
                    .append(" (").append(p.origin()).append(")\n");
        }
        for (Cancellation x : c.cancellations()) {
            sb.append("- 해지 메일 ").append(x.received()).append(", 이용 종료 ").append(x.endsOn())
                    .append(x.trial() ? " (무료 체험)" : "").append('\n');
        }
        return sb.toString().strip();
    }

    @Tool(description = "최근 6개월 구독 지출을 월별 합계와 카테고리별 합계·비중, 카테고리마다 많이 쓴 서비스로 알려 준다. "
            + "'요즘 구독비가 늘었어?', '어디에 제일 많이 써?' 같은 질문에 쓴다.")
    public String getSpendingTrend(ToolContext toolContext) {
        log.info("챗봇 도구 호출: getSpendingTrend");
        return guarded(toolContext, user -> {
            SpendingService.Spending s = spendingService.spending(user);
            StringBuilder sb = new StringBuilder("기간 ").append(s.from()).append(" ~ ").append(s.to())
                    .append(", 합계 ").append(won(s.total())).append(", 월평균 ").append(won(s.monthlyAverage())).append('\n');
            for (MonthTotal m : s.months()) {
                sb.append("- ").append(m.month()).append(' ').append(won(m.total()));
                if (m.current()) sb.append(" (이번 달, 남은 결제 예정 ").append(won(m.remaining())).append(" 포함)");
                sb.append('\n');
            }
            for (CategoryTotal c : s.categories()) {
                sb.append("- 카테고리 ").append(c.category()).append(' ').append(won(c.amount()))
                        .append(String.format(" (%.0f%%): ", c.share()))
                        .append(String.join(", ", c.services().stream()
                                .map(v -> v.name() + " " + won(v.amount())).toList()))
                        .append('\n');
            }
            if (s.unknownAmountPayments() > 0) {
                sb.append("- 금액을 모르는 결제 ").append(s.unknownAmountPayments()).append("건은 합계에서 빠짐\n");
            }
            return sb.toString().strip();
        });
    }

    @Tool(description = "해지를 검토해 볼 만한 구독 추천(거의 안 씀·다른 구독에 포함·같은 종류 여러 개)과 해지하면 아낄 수 있는 월 금액, "
            + "해지 페이지 주소를 알려 준다. '뭘 끊으면 좋을까?', '아낄 수 있는 구독 있어?' 같은 질문에 쓴다.")
    public String getCancelRecommendations(ToolContext toolContext) {
        log.info("챗봇 도구 호출: getCancelRecommendations");
        return guarded(toolContext, user -> {
            List<Recommendation> list = recommendationService.recommendations(user);
            if (list.isEmpty()) {
                return "해지 추천 없음(이용 빈도를 '거의 안 씀'으로 표시하거나 같은 종류 구독이 여러 개일 때 추천한다)";
            }
            StringBuilder sb = new StringBuilder();
            for (Recommendation r : list) {
                sb.append("- [").append(RECOMMENDATION.getOrDefault(r.type(), r.type())).append("] ").append(r.title())
                        .append(": ").append(r.detail());
                if (r.monthlySaving() != null) sb.append(" / 월 ").append(won(r.monthlySaving())).append(" 절약 가능");
                sb.append('\n');
                for (Target t : r.services()) {
                    sb.append("  - ").append(t.name()).append(t.monthlyAmount() != null ? " 월 " + won(t.monthlyAmount()) : "")
                            .append(t.cancelUrl() != null ? ", 해지 페이지 " + t.cancelUrl() : "").append('\n');
                }
            }
            return sb.toString().strip();
        });
    }

    @Tool(description = "이번 달 예상 구독 지출이 지난달보다 왜 늘었거나 줄었는지 구독별로 알려 준다(해지·새 구독·금액 변경·아직 결제 전). "
            + "'왜 이번 달 구독료가 더 많아?' 같은 질문에 쓴다.")
    public String getMonthOverMonthChanges(ToolContext toolContext) {
        log.info("챗봇 도구 호출: getMonthOverMonthChanges");
        return guarded(toolContext, user -> {
            DashboardService.Summary s = dashboardService.summary(user);
            StringBuilder sb = new StringBuilder("지난달 ").append(won(s.lastMonth())).append(" → 이번 달 예상 ")
                    .append(won(s.expectedThisMonth())).append(", 차이 ").append(won(s.change())).append('\n');
            for (ChangeItem c : s.changes()) {
                sb.append("- ").append(c.name()).append(": ").append(CHANGE.getOrDefault(c.reason(), c.reason()))
                        .append(", 지난달 ").append(won(c.lastMonth())).append(" → 이번 달 ").append(won(c.thisMonth()))
                        .append(" (").append(won(c.diff())).append(")\n");
            }
            return sb.toString().strip();
        });
    }

    // 계산에 ai-service가 필요해서, 꺼져 있으면 오류 대신 안내 문장을 AI에 돌려준다
    private static String guarded(ToolContext toolContext, Function<User, String> body) {
        try {
            return body.apply((User) toolContext.getContext().get(USER));
        } catch (AiServiceUnavailableException e) {
            return UNAVAILABLE;
        }
    }

    private static String won(BigDecimal amount) {
        return MyDataService.money(amount, "KRW");
    }
}
