package com.subguard.backend.chat;

import com.subguard.backend.ai.AiServiceClient;
import com.subguard.backend.ai.AiServiceUnavailableException;
import com.subguard.backend.domain.User;
import com.subguard.backend.subscription.DashboardService;
import com.subguard.backend.subscription.DashboardService.Summary;
import com.subguard.backend.subscription.DashboardService.Upcoming;
import com.subguard.backend.subscription.SubscriptionCandidateService;
import com.subguard.backend.subscription.SubscriptionCandidateService.Candidate;
import com.subguard.backend.subscription.SubscriptionCandidateService.Payment;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

// 챗봇 프롬프트의 {myData}에 넣을 사용자 구독 데이터 글(Spring AI 수업 3주차). 메일 원문·카드번호는 넣지 않고
// 대시보드와 같은 계산으로 나온 숫자만 쓴다
@Service
public class MyDataService {

    static final String UNAVAILABLE = "구독 데이터를 불러오지 못했다(ai-service가 꺼져 있음). 금액·날짜 질문에는 지금은 확인할 수 없다고 답한다.";

    private static final NumberFormat NUMBER = NumberFormat.getNumberInstance(Locale.KOREA);
    private static final Map<String, String> CYCLE = Map.of(
            "WEEKLY", "매주", "MONTHLY", "매월", "QUARTERLY", "3개월마다", "YEARLY", "매년");
    private static final Map<String, String> STATUS = Map.of(
            "ACTIVE", "이용 중", "CANCELLING", "해지 예정", "CANCELLED", "해지됨");
    private static final Map<String, String> USAGE = Map.of(
            "OFTEN", "자주 씀", "SOMETIMES", "가끔 씀", "RARELY", "거의 안 씀");

    // available이 false면 ai-service가 꺼져 구독을 계산하지 못한 것(candidates는 비어 있고 text는 안내 문장)
    public record MyData(List<Candidate> candidates, String text, boolean available) {
    }

    private final SubscriptionCandidateService candidateService;
    private final DashboardService dashboardService;

    public MyDataService(SubscriptionCandidateService candidateService, DashboardService dashboardService) {
        this.candidateService = candidateService;
        this.dashboardService = dashboardService;
    }

    public MyData snapshot(User user) {
        try {
            SubscriptionCandidateService.Result result = candidateService.candidates(user);
            return new MyData(result.candidates(), describe(result.candidates(), dashboardService.summary(result)), true);
        } catch (AiServiceUnavailableException e) {
            return new MyData(List.of(), UNAVAILABLE, false);
        }
    }

    // 해지 메일의 {lastPayment}: 그 이름의 구독에서 가장 최근 결제
    public String lastPayment(User user, String serviceName) {
        try {
            return candidateService.candidates(user).candidates().stream()
                    .filter(c -> c.name().equalsIgnoreCase(serviceName.trim()))
                    .findFirst()
                    .flatMap(MyDataService::latest)
                    .map(p -> p.date() + " " + money(p.amount(), p.currency()))
                    .orElse("기록 없음");
        } catch (AiServiceUnavailableException e) {
            return "기록 없음";
        }
    }

    static String describe(List<Candidate> candidates, Summary s) {
        StringBuilder sb = new StringBuilder();
        sb.append("이번 달: ").append(s.month()).append('\n');
        sb.append("- 이번 달 구독 지출 예상: ").append(won(s.expectedThisMonth()))
                .append(" (결제 완료 ").append(won(s.paidThisMonth()))
                .append(", 남은 결제 예정 ").append(won(s.remainingThisMonth())).append(")\n");
        sb.append("- 지난달 구독 지출: ").append(won(s.lastMonth())).append('\n');
        sb.append("- 이용 중인 구독 ").append(s.activeCount()).append("개, 해지 예정 ").append(s.cancellingCount())
                .append("개, 월 환산 합계 ").append(won(s.monthlyEquivalent())).append('\n');
        if (s.recommendationCount() > 0) {
            sb.append("- 해지 추천 ").append(s.recommendationCount()).append("건(구독 목록 화면에서 볼 수 있음)\n");
        }

        sb.append("\n[구독 목록]\n");
        if (candidates.isEmpty()) {
            sb.append("- 찾은 구독 없음(메일 수집이나 거래내역 CSV를 아직 올리지 않았을 수 있음)\n");
        }
        for (Candidate c : candidates) {
            sb.append("- ").append(c.name());
            if (c.category() != null) sb.append(" (").append(c.category()).append(')');
            sb.append(": ").append(STATUS.getOrDefault(c.status().name(), c.status().name()));
            if (c.amount() != null) sb.append(", ").append(money(c.amount(), c.currency()));
            if (c.cycle() != null) sb.append(", ").append(CYCLE.getOrDefault(c.cycle(), c.cycle()));
            if (c.lastPaidOn() != null) sb.append(", 마지막 결제 ").append(c.lastPaidOn());
            if (c.nextBillingOn() != null) {
                sb.append(c.status().name().equals("ACTIVE") ? ", 다음 결제 " : ", 해지일 ").append(c.nextBillingOn());
                if (c.nextBillingEstimated()) sb.append("(추정)");
            }
            if (c.registration() != null) sb.append(", 직접 등록");
            if (c.usage() != null) sb.append(", 이용 빈도 ").append(USAGE.getOrDefault(c.usage(), c.usage()));
            sb.append('\n');
        }

        if (!s.upcoming().isEmpty()) {
            sb.append("\n[다가오는 결제]\n");
            for (Upcoming u : s.upcoming()) {
                sb.append("- ").append(u.date()).append(' ').append(u.name());
                if (u.amount() != null) sb.append(' ').append(money(u.amount(), u.currency()));
                sb.append('\n');
            }
        }
        if (!s.alerts().isEmpty()) {
            sb.append("\n[이상결제 알림]\n");
            for (AiServiceClient.Alert a : s.alerts()) {
                sb.append("- ").append(a.name()).append(": ").append(a.title()).append('\n');
            }
        }
        return sb.toString();
    }

    private static Optional<Payment> latest(Candidate c) {
        return c.payments().stream().filter(p -> p.date() != null).findFirst();
    }

    private static String won(BigDecimal amount) {
        return amount == null ? "알 수 없음" : NUMBER.format(amount.setScale(0, RoundingMode.HALF_UP)) + "원";
    }

    static String money(BigDecimal amount, String currency) {
        if (amount == null) return "금액 모름";
        if (currency == null || currency.equals("KRW")) return won(amount);
        return currency + " " + amount.stripTrailingZeros().toPlainString();
    }
}
