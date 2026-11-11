package com.subguard.backend.subscription;

import com.subguard.backend.domain.User;
import com.subguard.backend.subscription.SubscriptionCandidateService.Candidate;
import com.subguard.backend.subscription.SubscriptionCandidateService.Payment;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

// 지출 분석: 최근 몇 달의 구독 지출을 월별·카테고리별·서비스별로 나눈다. 이번 달은 대시보드처럼 결제 완료 + 남은 예정
@Service
public class SpendingService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    // 이번 달을 포함해 보여줄 달 수
    static final int MONTHS = 6;
    // 사전에 카테고리가 없는 서비스(동네헬스장 등)
    static final String NO_CATEGORY = "기타";

    private final SubscriptionCandidateService candidateService;
    private final ExchangeRateService exchangeRateService;

    public SpendingService(SubscriptionCandidateService candidateService, ExchangeRateService exchangeRateService) {
        this.candidateService = candidateService;
        this.exchangeRateService = exchangeRateService;
    }

    // 한 달의 구독 지출(원화). 이번 달(current)이면 total에 남은 결제 예정(remaining)이 들어 있다.
    // byCategory는 금액이 큰 카테고리부터
    public record MonthTotal(YearMonth month, BigDecimal total, BigDecimal remaining, boolean current,
                             Map<String, BigDecimal> byCategory) {
    }

    public record ServiceTotal(String name, BigDecimal amount, int payments) {
    }

    // 기간 전체의 카테고리 합계와 비중(%), 그 카테고리의 서비스(금액이 큰 순)
    public record CategoryTotal(String category, BigDecimal amount, double share, List<ServiceTotal> services) {
    }

    // 금액은 원화. 외화는 오늘 환율로 바꾸고, 환율을 받지 못한 통화만 foreign에 따로 모은다.
    // unknownAmountPayments: 금액을 모르는 결제 수(합계에 들어가지 않음)
    public record Spending(YearMonth from, YearMonth to, List<MonthTotal> months, List<CategoryTotal> categories,
                           BigDecimal total, BigDecimal monthlyAverage, int unknownAmountPayments,
                           Map<String, BigDecimal> foreign, Map<String, BigDecimal> exchangeRates,
                           LocalDate exchangeRateDate) {
    }

    public Spending spending(User user) {
        return compute(candidateService.candidates(user).candidates(), LocalDate.now(KST), exchangeRateService.current());
    }

    static Spending compute(List<Candidate> candidates, LocalDate today, ExchangeRateService.Rates fx) {
        Map<String, BigDecimal> rates = fx.krwPerUnit();
        YearMonth to = YearMonth.from(today);
        YearMonth from = to.minusMonths(MONTHS - 1);
        Map<YearMonth, Map<String, BigDecimal>> byMonth = new TreeMap<>();
        for (YearMonth m = from; !m.isAfter(to); m = m.plusMonths(1)) {
            byMonth.put(m, new LinkedHashMap<>());
        }
        Map<String, Map<String, ServiceTotal>> byCategory = new LinkedHashMap<>();
        Map<String, BigDecimal> foreign = new TreeMap<>();
        Map<String, BigDecimal> usedRates = new TreeMap<>();
        BigDecimal remaining = BigDecimal.ZERO;
        int unknown = 0;
        for (Candidate c : candidates) {
            String category = c.category() != null ? c.category() : NO_CATEGORY;
            for (Payment p : c.payments()) {
                YearMonth m = YearMonth.from(p.date());
                if (m.isBefore(from) || m.isAfter(to)) {
                    continue;
                }
                Payment counted = DashboardService.withAmount(c, p);
                BigDecimal won = DashboardService.toKrw(counted.amount(), counted.currency(), rates);
                if (counted.amount() == null) {
                    unknown++;
                    continue;
                }
                if (won == null) {
                    foreign.merge(counted.currency(), counted.amount(), BigDecimal::add);
                    continue;
                }
                if (!DashboardService.krw(counted.currency())) {
                    usedRates.put(counted.currency(), rates.get(counted.currency()));
                }
                add(byMonth.get(m), byCategory, category, c.name(), won, 1);
            }
            BigDecimal left = DashboardService.remainingThisMonth(c, today, rates);
            if (left.signum() > 0) {
                remaining = remaining.add(left);
                add(byMonth.get(to), byCategory, category, c.name(), left, 0);
            }
        }

        List<MonthTotal> months = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (Map.Entry<YearMonth, Map<String, BigDecimal>> e : byMonth.entrySet()) {
            BigDecimal sum = e.getValue().values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            total = total.add(sum);
            boolean current = e.getKey().equals(to);
            months.add(new MonthTotal(e.getKey(), sum, current ? remaining : BigDecimal.ZERO, current,
                    sortedByAmount(e.getValue())));
        }
        BigDecimal grand = total;
        List<CategoryTotal> categories = byCategory.entrySet().stream()
                .map(e -> {
                    List<ServiceTotal> services = e.getValue().values().stream()
                            .sorted(Comparator.comparing(ServiceTotal::amount).reversed().thenComparing(ServiceTotal::name))
                            .toList();
                    BigDecimal amount = services.stream().map(ServiceTotal::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
                    double share = grand.signum() == 0 ? 0
                            : amount.multiply(BigDecimal.valueOf(100)).divide(grand, 1, RoundingMode.HALF_UP).doubleValue();
                    return new CategoryTotal(e.getKey(), amount, share, services);
                })
                .sorted(Comparator.comparing(CategoryTotal::amount).reversed().thenComparing(CategoryTotal::category))
                .toList();
        BigDecimal average = total.divide(BigDecimal.valueOf(MONTHS), 0, RoundingMode.HALF_UP);
        return new Spending(from, to, months, categories, total, average, unknown, foreign, usedRates,
                usedRates.isEmpty() ? null : fx.date());
    }

    private static void add(Map<String, BigDecimal> month, Map<String, Map<String, ServiceTotal>> byCategory,
                            String category, String name, BigDecimal won, int payments) {
        month.merge(category, won, BigDecimal::add);
        byCategory.computeIfAbsent(category, k -> new LinkedHashMap<>())
                .merge(name, new ServiceTotal(name, won, payments),
                        (a, b) -> new ServiceTotal(name, a.amount().add(b.amount()), a.payments() + b.payments()));
    }

    private static Map<String, BigDecimal> sortedByAmount(Map<String, BigDecimal> amounts) {
        Map<String, BigDecimal> sorted = new LinkedHashMap<>();
        amounts.entrySet().stream()
                .sorted(Map.Entry.<String, BigDecimal>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .forEach(e -> sorted.put(e.getKey(), e.getValue()));
        return sorted;
    }
}
