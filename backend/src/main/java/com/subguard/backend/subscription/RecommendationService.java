package com.subguard.backend.subscription;

import com.subguard.backend.domain.User;
import com.subguard.backend.subscription.SubscriptionCandidateService.Candidate;
import com.subguard.backend.subscription.SubscriptionCandidateService.Status;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

// 해지 추천: 이용 중인 구독 중 '거의 안 씀'으로 표시한 것, 다른 구독에 포함된 것, 같은 종류가 여러 개인 것을 찾는다.
// 아낄 수 있는 금액은 월 환산 금액(원화, 외화는 오늘 환율)
@Service
public class RecommendationService {

    // 여러 개를 함께 구독하면 겹친다고 볼 수 있는 카테고리(통신·멤버십 등은 서로 다른 혜택이라 제외)
    static final List<String> OVERLAP_CATEGORIES = List.of("영상", "음악", "클라우드", "AI", "도서");

    // 앞 서비스에 뒤 서비스가 포함된 경우와 그 이유
    record Included(String includes, String included, String why) {
    }

    static final List<Included> INCLUDED = List.of(
            new Included("YouTube Premium", "YouTube Music", "YouTube Premium에 YouTube Music이 포함되어 있습니다"),
            new Included("Google AI Pro (Gemini)", "Google One", "Google AI Pro에 Google One 저장공간(2TB)이 포함되어 있습니다"));

    private final SubscriptionCandidateService candidateService;
    private final ExchangeRateService exchangeRateService;

    public RecommendationService(SubscriptionCandidateService candidateService, ExchangeRateService exchangeRateService) {
        this.candidateService = candidateService;
        this.exchangeRateService = exchangeRateService;
    }

    // monthlyAmount: 월 환산 금액(원화, 모르면 null), usage: 사용자가 표시한 이용 빈도, cancelUrl: 해지(구독 관리) 페이지(모르면 null)
    public record Target(String name, String category, BigDecimal monthlyAmount, String usage, String cancelUrl) {
    }

    // type: RARELY_USED(거의 안 씀), INCLUDED(다른 구독에 포함), SAME_CATEGORY(같은 종류 여러 개)
    // services: 해지를 검토할 구독(SAME_CATEGORY는 같은 종류 전체), monthlySaving: 해지하면 아낄 수 있는 월 금액
    public record Recommendation(String type, String title, String detail, List<Target> services,
                                 BigDecimal monthlySaving) {
    }

    public List<Recommendation> recommendations(User user) {
        return compute(candidateService.candidates(user).candidates(), exchangeRateService.current().krwPerUnit());
    }

    static List<Recommendation> compute(List<Candidate> candidates, Map<String, BigDecimal> rates) {
        List<Candidate> active = candidates.stream()
                .filter(c -> c.status() == Status.ACTIVE && !"앱마켓".equals(c.category())).toList();
        List<Recommendation> result = new ArrayList<>();

        for (Candidate c : active) {
            if ("RARELY".equals(c.usage())) {
                BigDecimal saving = krw(c, rates);
                result.add(new Recommendation("RARELY_USED", "거의 안 쓰는 구독 · " + c.name(),
                        "이용 빈도를 '거의 안 씀'으로 표시했습니다."
                                + (saving != null ? " 해지하면 월 " + won(saving) + "을 아낄 수 있습니다." : ""),
                        List.of(target(c, rates)), saving));
            }
        }

        Map<String, Candidate> byName = new LinkedHashMap<>();
        active.forEach(c -> byName.putIfAbsent(c.name(), c));
        for (Included pair : INCLUDED) {
            Candidate big = byName.get(pair.includes());
            Candidate small = byName.get(pair.included());
            if (big != null && small != null) {
                BigDecimal saving = krw(small, rates);
                result.add(new Recommendation("INCLUDED", "다른 구독에 포함 · " + small.name(),
                        pair.why() + ". " + small.name() + "을(를) 따로 결제하고 있다면 해지해도 됩니다.",
                        List.of(target(small, rates)), saving));
            }
        }

        for (String category : OVERLAP_CATEGORIES) {
            List<Candidate> group = active.stream().filter(c -> category.equals(c.category())).toList();
            if (group.size() < 2) {
                continue;
            }
            // 자주 쓴다고 표시한 구독은 남기고, 표시가 없으면 가장 비싼 하나를 남긴다고 보고 최소로 아낄 수 있는 금액을 센다
            List<BigDecimal> amounts = group.stream().map(c -> krw(c, rates)).filter(Objects::nonNull).toList();
            BigDecimal total = amounts.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            List<Candidate> often = group.stream().filter(c -> "OFTEN".equals(c.usage())).toList();
            BigDecimal kept = often.isEmpty()
                    ? amounts.stream().max(Comparator.naturalOrder()).orElse(BigDecimal.ZERO)
                    : often.stream().map(c -> krw(c, rates)).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal saving = total.subtract(kept);
            if (often.size() == group.size() || saving.signum() <= 0) {
                continue;
            }
            String names = String.join(", ", group.stream().map(Candidate::name).toList());
            result.add(new Recommendation("SAME_CATEGORY", "같은 종류 구독 " + group.size() + "개 · " + category,
                    names + "을(를) 함께 구독 중입니다. " + (often.isEmpty()
                            ? "하나만 남기면 월 최소 " + won(saving) + "을 아낄 수 있습니다."
                            : "자주 쓰는 구독만 남기면 월 " + won(saving) + "을 아낄 수 있습니다."),
                    group.stream().map(c -> target(c, rates)).toList(), saving));
        }
        return result;
    }

    private static Target target(Candidate c, Map<String, BigDecimal> rates) {
        return new Target(c.name(), c.category(), krw(c, rates), c.usage(), CancelLinks.of(c.name(), c.rawNames()));
    }

    // 월 환산 금액(원화). 금액을 모르거나 환율이 없는 외화면 null
    private static BigDecimal krw(Candidate c, Map<String, BigDecimal> rates) {
        return Optional.ofNullable(c.monthlyAmount())
                .map(m -> DashboardService.toKrw(m, c.currency(), rates)).orElse(null);
    }

    private static String won(BigDecimal amount) {
        return String.format("%,d원", amount.setScale(0, java.math.RoundingMode.HALF_UP).longValue());
    }
}
