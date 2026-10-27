package com.subguard.backend.subscription;

import com.subguard.backend.domain.User;
import com.subguard.backend.subscription.SubscriptionCandidateService.Candidate;
import com.subguard.backend.subscription.SubscriptionCandidateService.Payment;
import com.subguard.backend.subscription.SubscriptionCandidateService.Status;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

// 구독 후보로 대시보드 숫자(이번 달 구독 지출·구독 개수·전월 대비 변화·다가오는 결제)를 계산한다
@Service
public class DashboardService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    // 다가오는 결제로 보여줄 기간과 개수
    static final int UPCOMING_DAYS = 30;
    static final int UPCOMING_LIMIT = 5;

    private final SubscriptionCandidateService candidateService;

    public DashboardService(SubscriptionCandidateService candidateService) {
        this.candidateService = candidateService;
    }

    public record Upcoming(String name, LocalDate date, BigDecimal amount, String currency, boolean estimated,
                           String cycle) {
    }

    // 금액은 원화 기준. 외화 결제는 foreignThisMonth에 통화별로 따로 모은다
    // expectedThisMonth = 이번 달 결제 완료(paidThisMonth) + 이번 달 안에 남은 결제 예정(remainingThisMonth)
    // change·changeRate는 이번 달 예상 금액과 지난달 결제 금액의 차이(지난달 결제가 없으면 changeRate는 null)
    public record Summary(YearMonth month, BigDecimal paidThisMonth, BigDecimal remainingThisMonth,
                          BigDecimal expectedThisMonth, BigDecimal lastMonth, BigDecimal change, Double changeRate,
                          Map<String, BigDecimal> foreignThisMonth, int unknownAmountPayments, int activeCount,
                          int cancellingCount, BigDecimal monthlyEquivalent, List<Upcoming> upcoming) {
    }

    public Summary summary(User user) {
        return compute(candidateService.candidates(user).candidates(), LocalDate.now(KST));
    }

    private static boolean krw(String currency) {
        return currency == null || "KRW".equals(currency);
    }

    // 결제 예정 금액: 결제된 금액을 모르면 예고 메일의 예정 금액을 쓴다
    private static BigDecimal expectedAmount(Candidate c) {
        return c.amount() != null ? c.amount() : c.scheduledAmount();
    }

    static Summary compute(List<Candidate> candidates, LocalDate today) {
        YearMonth month = YearMonth.from(today);
        YearMonth previous = month.minusMonths(1);
        BigDecimal paid = BigDecimal.ZERO;
        BigDecimal last = BigDecimal.ZERO;
        BigDecimal remaining = BigDecimal.ZERO;
        BigDecimal monthlyEquivalent = BigDecimal.ZERO;
        Map<String, BigDecimal> foreign = new TreeMap<>();
        int unknown = 0;
        for (Candidate c : candidates) {
            for (Payment p : c.payments()) {
                YearMonth m = YearMonth.from(p.date());
                if (!m.equals(month) && !m.equals(previous)) {
                    continue;
                }
                // 금액 없는 영수증은 사용자가 직접 입력한 금액이 있으면 그것으로 센다
                BigDecimal amount = p.amount() != null ? p.amount() : c.amountEdited() ? c.amount() : null;
                String currency = p.amount() != null ? p.currency() : c.currency();
                if (amount == null) {
                    if (m.equals(month)) {
                        unknown++;
                    }
                } else if (!krw(currency)) {
                    if (m.equals(month)) {
                        foreign.merge(currency, amount, BigDecimal::add);
                    }
                } else if (m.equals(month)) {
                    paid = paid.add(amount);
                } else {
                    last = last.add(amount);
                }
            }
            if (c.status() != Status.ACTIVE) {
                continue;
            }
            BigDecimal amount = expectedAmount(c);
            if (c.nextBillingOn() != null && !c.nextBillingOn().isBefore(today)
                    && YearMonth.from(c.nextBillingOn()).equals(month) && amount != null && krw(c.currency())) {
                remaining = remaining.add(amount);
            }
            if (c.monthlyAmount() != null && krw(c.currency())) {
                monthlyEquivalent = monthlyEquivalent.add(c.monthlyAmount());
            }
        }
        BigDecimal expected = paid.add(remaining);
        BigDecimal change = expected.subtract(last);
        Double changeRate = last.signum() == 0 ? null
                : change.multiply(BigDecimal.valueOf(100)).divide(last, 1, RoundingMode.HALF_UP).doubleValue();

        List<Upcoming> upcoming = candidates.stream()
                .filter(c -> c.status() == Status.ACTIVE && c.nextBillingOn() != null
                        && !c.nextBillingOn().isBefore(today) && !c.nextBillingOn().isAfter(today.plusDays(UPCOMING_DAYS)))
                .sorted(Comparator.comparing(Candidate::nextBillingOn).thenComparing(Candidate::name))
                .limit(UPCOMING_LIMIT)
                .map(c -> new Upcoming(c.name(), c.nextBillingOn(), expectedAmount(c), c.currency(),
                        c.nextBillingEstimated(), c.cycle()))
                .toList();
        int active = (int) candidates.stream().filter(c -> c.status() == Status.ACTIVE).count();
        int cancelling = (int) candidates.stream().filter(c -> c.status() == Status.CANCELLING).count();
        return new Summary(month, paid, remaining, expected, last, change, changeRate, foreign, unknown, active,
                cancelling, monthlyEquivalent, upcoming);
    }
}
