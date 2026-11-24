package com.subguard.backend.subscription;

import com.subguard.backend.ai.AiServiceClient;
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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

// 구독 후보로 대시보드 숫자(이번 달 구독 지출·구독 개수·전월 대비 변화·다가오는 결제)를 계산한다. 외화는 오늘 환율로 원화로 바꾼다
@Service
public class DashboardService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    // 다가오는 결제로 보여줄 기간과 개수
    static final int UPCOMING_DAYS = 30;
    static final int UPCOMING_LIMIT = 5;

    private final SubscriptionCandidateService candidateService;
    private final ExchangeRateService exchangeRateService;
    private final AiServiceClient aiServiceClient;

    public DashboardService(SubscriptionCandidateService candidateService, ExchangeRateService exchangeRateService,
                            AiServiceClient aiServiceClient) {
        this.candidateService = candidateService;
        this.exchangeRateService = exchangeRateService;
        this.aiServiceClient = aiServiceClient;
    }

    public record Upcoming(String name, LocalDate date, BigDecimal amount, String currency, boolean estimated,
                           String cycle) {
    }

    // 전월 대비 변동 근거: 구독 하나의 지난달 결제와 이번 달(결제 완료 + 남은 예정) 금액, 차이와 이유
    // reason: CANCELLED(해지), NEW(새 구독), RESUMED(지난달 결제 없음), NOT_YET(이번 달 결제 없음), CHANGED(금액 변경)
    public record ChangeItem(String name, BigDecimal lastMonth, BigDecimal thisMonth, BigDecimal diff, String reason,
                             LocalDate cancelledOn, LocalDate nextBillingOn) {
    }

    // 금액은 원화 기준. 외화 결제는 오늘 환율로 원화로 바꿔 합계에 넣고(convertedThisMonth에 원래 금액, exchangeRates에 쓴 환율),
    // 환율을 받지 못한 통화만 foreignThisMonth에 따로 모은다
    // expectedThisMonth = 이번 달 결제 완료(paidThisMonth) + 이번 달 안에 남은 결제 예정(remainingThisMonth)
    // change·changeRate는 이번 달 예상 금액과 지난달 결제 금액의 차이(지난달 결제가 없으면 changeRate는 null),
    // changes는 그 차이를 구독별로 나눈 근거(차이가 큰 순, 모두 더하면 change)
    // trend는 이번 달을 포함한 최근 6개월 구독 지출(지출 분석 화면과 같은 계산, 이번 달은 expectedThisMonth와 같음)
    // recommendationCount는 해지 추천 건수(구독 목록 화면에서 자세히 보여줌)
    public record Summary(YearMonth month, BigDecimal paidThisMonth, BigDecimal remainingThisMonth,
                          BigDecimal expectedThisMonth, BigDecimal lastMonth, BigDecimal change, Double changeRate,
                          Map<String, BigDecimal> foreignThisMonth, Map<String, BigDecimal> convertedThisMonth,
                          Map<String, BigDecimal> exchangeRates, LocalDate exchangeRateDate,
                          int unknownAmountPayments, int activeCount, int cancellingCount,
                          BigDecimal monthlyEquivalent, List<Upcoming> upcoming, List<ChangeItem> changes,
                          List<AiServiceClient.Alert> alerts, List<SpendingService.MonthTotal> trend,
                          int recommendationCount) {
    }

    public Summary summary(User user) {
        return summary(candidateService.candidates(user));
    }

    // 이미 계산한 구독 후보로 요약을 만든다(챗봇이 같은 후보로 데이터 글과 명령 처리를 함께 할 때)
    public Summary summary(SubscriptionCandidateService.Result result) {
        LocalDate today = LocalDate.now(KST);
        List<AiServiceClient.Alert> alerts = aiServiceClient.anomalies(anomalyRequest(result, today));
        return compute(result.candidates(), today, exchangeRateService.current(), alerts);
    }

    // 이상결제 탐지(ai-service /anomalies)에 보낼 구독별 결제 시계열. 사용자가 숨긴 구독은 보내지 않는다
    static AiServiceClient.AnomalyRequest anomalyRequest(SubscriptionCandidateService.Result result, LocalDate today) {
        List<AiServiceClient.AnomalySubscription> subs = result.candidates().stream()
                .map(c -> new AiServiceClient.AnomalySubscription(c.name(), c.category(), c.known(), c.status().name(),
                        c.cycle(), c.payments().stream().map(DashboardService::anomalyPayment).toList(),
                        c.rawPayments().stream().map(DashboardService::anomalyPayment).toList(),
                        c.cancellations().stream()
                                .map(x -> new AiServiceClient.AnomalyCancellation(x.received(), x.endsOn(), x.trial()))
                                .toList(),
                        c.trialMails(), c.scheduledAmount(), c.scheduledOn()))
                .toList();
        return new AiServiceClient.AnomalyRequest(today, result.coverage(), subs);
    }

    private static AiServiceClient.AnomalyPayment anomalyPayment(Payment p) {
        return new AiServiceClient.AnomalyPayment(p.date(), p.amount(), p.currency(), p.source().name(), p.origin());
    }

    static boolean krw(String currency) {
        return currency == null || "KRW".equals(currency);
    }

    // 결제 예정 금액: 결제된 금액을 모르면 예고 메일의 예정 금액을 쓴다
    private static BigDecimal expectedAmount(Candidate c) {
        return c.amount() != null ? c.amount() : c.scheduledAmount();
    }

    // 결제 하나의 금액과 통화. 금액 없는 영수증은 사용자가 직접 입력한 금액이 있으면 그것으로 센다(없으면 금액 null)
    static Payment withAmount(Candidate c, Payment p) {
        if (p.amount() != null || !c.amountEdited()) {
            return p;
        }
        return new Payment(p.date(), c.amount(), c.currency(), p.source(), p.origin());
    }

    // 이번 달 안에 남은 결제 예정 금액(원화). 이용 중이고 다음 결제일이 오늘~이번 달 말일 때만, 아니면 0. 환율이 없는 외화도 0
    static BigDecimal remainingThisMonth(Candidate c, LocalDate today, Map<String, BigDecimal> rates) {
        if (c.status() != Status.ACTIVE || c.nextBillingOn() == null || c.nextBillingOn().isBefore(today)
                || !YearMonth.from(c.nextBillingOn()).equals(YearMonth.from(today))) {
            return BigDecimal.ZERO;
        }
        BigDecimal amount = toKrw(expectedAmount(c), c.currency(), rates);
        return amount == null ? BigDecimal.ZERO : amount;
    }

    // 원화로 바꾼 금액. 외화인데 환율이 없으면 null
    static BigDecimal toKrw(BigDecimal amount, String currency, Map<String, BigDecimal> rates) {
        if (amount == null || krw(currency)) {
            return amount;
        }
        BigDecimal rate = rates.get(currency);
        return rate == null ? null : amount.multiply(rate).setScale(0, RoundingMode.HALF_UP);
    }

    static Summary compute(List<Candidate> candidates, LocalDate today) {
        return compute(candidates, today, ExchangeRateService.Rates.NONE);
    }

    static Summary compute(List<Candidate> candidates, LocalDate today, ExchangeRateService.Rates fx) {
        return compute(candidates, today, fx, List.of());
    }

    static Summary compute(List<Candidate> candidates, LocalDate today, ExchangeRateService.Rates fx,
                           List<AiServiceClient.Alert> alerts) {
        Map<String, BigDecimal> rates = fx.krwPerUnit();
        YearMonth month = YearMonth.from(today);
        YearMonth previous = month.minusMonths(1);
        BigDecimal paid = BigDecimal.ZERO;
        BigDecimal last = BigDecimal.ZERO;
        BigDecimal remaining = BigDecimal.ZERO;
        BigDecimal monthlyEquivalent = BigDecimal.ZERO;
        Map<String, BigDecimal> foreign = new TreeMap<>();
        Map<String, BigDecimal> converted = new TreeMap<>();
        Map<String, BigDecimal> usedRates = new TreeMap<>();
        int unknown = 0;
        List<ChangeItem> changes = new ArrayList<>();
        for (Candidate c : candidates) {
            BigDecimal cThis = BigDecimal.ZERO;
            BigDecimal cLast = BigDecimal.ZERO;
            for (Payment p : c.payments()) {
                YearMonth m = YearMonth.from(p.date());
                if (!m.equals(month) && !m.equals(previous)) {
                    continue;
                }
                Payment counted = withAmount(c, p);
                BigDecimal amount = counted.amount();
                String currency = counted.currency();
                BigDecimal won = toKrw(amount, currency, rates);
                if (amount == null) {
                    if (m.equals(month)) {
                        unknown++;
                    }
                } else if (won == null) {
                    if (m.equals(month)) {
                        foreign.merge(currency, amount, BigDecimal::add);
                    }
                } else {
                    if (!krw(currency)) {
                        usedRates.put(currency, rates.get(currency));
                        if (m.equals(month)) {
                            converted.merge(currency, amount, BigDecimal::add);
                        }
                    }
                    if (m.equals(month)) {
                        cThis = cThis.add(won);
                    } else {
                        cLast = cLast.add(won);
                    }
                }
            }
            paid = paid.add(cThis);
            last = last.add(cLast);
            BigDecimal cRemaining = remainingThisMonth(c, today, rates);
            remaining = remaining.add(cRemaining);
            cThis = cThis.add(cRemaining);
            if (c.status() == Status.ACTIVE) {
                BigDecimal monthly = toKrw(c.monthlyAmount(), c.currency(), rates);
                if (monthly != null) {
                    monthlyEquivalent = monthlyEquivalent.add(monthly);
                }
            }
            if (cThis.compareTo(cLast) != 0) {
                changes.add(new ChangeItem(c.name(), cLast, cThis, cThis.subtract(cLast),
                        changeReason(c, cLast, cThis, month), c.cancelledOn(), c.nextBillingOn()));
            }
        }
        changes.sort(Comparator.comparing((ChangeItem i) -> i.diff().abs()).reversed().thenComparing(ChangeItem::name));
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
        return new Summary(month, paid, remaining, expected, last, change, changeRate, foreign, converted, usedRates,
                usedRates.isEmpty() ? null : fx.date(), unknown, active, cancelling, monthlyEquivalent, upcoming, changes, alerts,
                SpendingService.compute(candidates, today, fx).months(),
                RecommendationService.compute(candidates, rates).size());
    }

    // 구독 하나의 금액이 왜 달라졌는지. 이번 달이 0이면 해지했거나 아직 이번 달 결제가 없는 것,
    // 지난달이 0이면 이번 달 처음 결제했거나(새 구독) 지난달만 결제가 없던 것
    private static String changeReason(Candidate c, BigDecimal last, BigDecimal now, YearMonth month) {
        if (now.signum() == 0) {
            return c.status() == Status.ACTIVE ? "NOT_YET" : "CANCELLED";
        }
        if (last.signum() == 0) {
            boolean paidBefore = c.payments().stream().anyMatch(p -> YearMonth.from(p.date()).isBefore(month));
            return paidBefore ? "RESUMED" : "NEW";
        }
        return "CHANGED";
    }
}
