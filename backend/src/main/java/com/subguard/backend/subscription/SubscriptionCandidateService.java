package com.subguard.backend.subscription;

import com.subguard.backend.ai.AiServiceClient;
import com.subguard.backend.domain.EmailReceipt;
import com.subguard.backend.domain.PaymentHistory;
import com.subguard.backend.domain.Subscription;
import com.subguard.backend.domain.User;
import com.subguard.backend.repository.EmailReceiptRepository;
import com.subguard.backend.repository.PaymentHistoryRepository;
import com.subguard.backend.repository.SubscriptionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

// 수집한 메일·CSV 결제를 정규화된 가맹점명으로 묶고 결제 주기를 판별해 구독 후보를 계산한다(DB에 저장하지 않음)
@Service
public class SubscriptionCandidateService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    // 신뢰도가 이 값 이상인 묶음만 구독 후보로 보여준다
    static final int MIN_CONFIDENCE = 40;

    private final EmailReceiptRepository receiptRepository;
    private final PaymentHistoryRepository paymentRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final AiServiceClient aiServiceClient;

    public SubscriptionCandidateService(EmailReceiptRepository receiptRepository,
                                        PaymentHistoryRepository paymentRepository,
                                        SubscriptionRepository subscriptionRepository,
                                        AiServiceClient aiServiceClient) {
        this.receiptRepository = receiptRepository;
        this.paymentRepository = paymentRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.aiServiceClient = aiServiceClient;
    }

    public enum Source {EMAIL, CSV}

    // PAID: 결제됨, SCHEDULED: 결제 예고(date 없음, nextBillingOn=예정일), CANCELLED: 해지(nextBillingOn=해지일)
    public enum Kind {PAID, SCHEDULED, CANCELLED}

    // 해지 상태: ACTIVE(이용 중), CANCELLING(해지 예정, 해지일 전), CANCELLED(해지됨)
    public enum Status {ACTIVE, CANCELLING, CANCELLED}

    // 메일 한 통 또는 CSV 한 줄을 같은 형태로 바꾼 것
    record Evidence(String rawName, Source source, Kind kind, BigDecimal amount, String currency,
                    LocalDate date, LocalDate nextBillingOn) {
    }

    // 같은 결제를 한 번으로 센 실제 결제(최근 순). amount가 null이면 금액 없는 영수증
    public record Payment(LocalDate date, BigDecimal amount, String currency, Source source) {
    }

    // 결제 주기 판별기(ai-service /periodicity). 테스트에서는 가짜를 넣는다
    public interface PeriodicityDetector
            extends Function<List<AiServiceClient.PaymentSeries>, List<AiServiceClient.Periodicity>> {
    }

    // amountEdited=true면 금액을 사용자가 직접 입력한 값
    // cycle: WEEKLY/MONTHLY/QUARTERLY/YEARLY(null이면 주기 미확인), monthlyAmount: 금액을 한 달 기준으로 바꾼 값
    public record Candidate(String name, String category, Status status, LocalDate cancelledOn, BigDecimal amount,
                            boolean amountEdited, String currency, LocalDate lastPaidOn, LocalDate nextBillingOn,
                            boolean nextBillingEstimated, BigDecimal scheduledAmount, LocalDate scheduledOn,
                            int confidence, List<String> reasons, List<Source> sources, int paymentCount,
                            List<String> rawNames, String cycle, Double cycleIntervalDays, BigDecimal monthlyAmount,
                            List<Payment> payments) {
    }

    // method: dictionary/similarity/cleaned(ai-service) 또는 payment(같은 결제라서 다른 이름 묶음에 합침)
    public record NormalizationRow(String raw, String normalized, String category, String method, int count,
                                   List<Source> sources) {
    }

    // hidden: 사용자가 구독 목록에서 숨긴 후보(숨긴 뒤 새 결제가 없는 것)
    public record Result(List<Candidate> candidates, List<Candidate> hidden, List<NormalizationRow> normalization) {
    }

    public Result candidates(User user) {
        List<Evidence> evidence = new ArrayList<>();
        for (EmailReceipt r : receiptRepository.findByUserIdOrderByReceivedAtDesc(user.getId())) {
            if (r.getMerchant() == null || r.getExtractedAt() == null || "OTHER".equals(r.getMailType())) {
                continue;
            }
            Kind kind = "SCHEDULED".equals(r.getMailType()) ? Kind.SCHEDULED
                    : "CANCELLED".equals(r.getMailType()) ? Kind.CANCELLED : Kind.PAID;
            LocalDate received = r.getReceivedAt() == null ? null : r.getReceivedAt().atZone(KST).toLocalDate();
            LocalDate date = kind == Kind.PAID ? (r.getBilledOn() != null ? r.getBilledOn() : received) : null;
            // 해지일이 메일에 없으면 받은 날 해지된 것으로 본다
            LocalDate next = kind == Kind.CANCELLED && r.getNextBillingOn() == null ? received : r.getNextBillingOn();
            evidence.add(new Evidence(r.getMerchant(), Source.EMAIL, kind, r.getAmount(), r.getCurrency(), date, next));
        }
        for (PaymentHistory p : paymentRepository.findByUserIdOrderByPaidAtDescIdDesc(user.getId())) {
            evidence.add(new Evidence(p.getMerchantRawName(), Source.CSV, Kind.PAID, p.getAmount(), "KRW",
                    p.getPaidAt(), null));
        }
        List<String> rawNames = evidence.stream().map(Evidence::rawName).distinct().toList();
        Map<String, AiServiceClient.NormalizedName> normalized = aiServiceClient.normalize(rawNames).stream()
                .collect(Collectors.toMap(AiServiceClient.NormalizedName::raw, Function.identity(), (a, b) -> a));
        List<Subscription> manual = subscriptionRepository.findByUserId(user.getId()).stream()
                .filter(s -> s.getDetectionSource() == Subscription.DetectionSource.MANUAL).toList();
        Map<String, BigDecimal> edited = new HashMap<>();
        Map<String, LocalDate> hidden = new HashMap<>();
        for (Subscription s : manual) {
            if (s.getAmount() != null) {
                edited.putIfAbsent(s.getMerchantName(), s.getAmount());
            }
            if (s.getHiddenAt() != null) {
                hidden.putIfAbsent(s.getMerchantName(), s.getHiddenAt().atZone(KST).toLocalDate());
            }
        }
        return compute(evidence, normalized, LocalDate.now(KST), edited, hidden, aiServiceClient::periodicity);
    }

    private Subscription manualRow(User user, String name) {
        return subscriptionRepository.findByUserIdAndMerchantName(user.getId(), name)
                .filter(s -> s.getDetectionSource() == Subscription.DetectionSource.MANUAL)
                .orElseGet(() -> {
                    Subscription created = new Subscription();
                    created.setUser(user);
                    created.setMerchantName(name);
                    created.setDetectionSource(Subscription.DetectionSource.MANUAL);
                    return created;
                });
    }

    // 직접 입력한 금액도 숨김도 없으면 행이 필요 없으므로 지운다
    private void saveOrDelete(Subscription row) {
        if (row.getAmount() == null && row.getHiddenAt() == null) {
            if (row.getId() != null) {
                subscriptionRepository.delete(row);
            }
            return;
        }
        row.setUpdatedAt(Instant.now());
        subscriptionRepository.save(row);
    }

    // 구독 목록에서 숨기거나 다시 보이게 한다. 메일·거래 데이터는 지우지 않는다
    @Transactional
    public void setHidden(User user, String name, boolean hidden) {
        Subscription row = manualRow(user, name);
        row.setHiddenAt(hidden ? Instant.now() : null);
        saveOrDelete(row);
    }

    // 구독 후보의 금액을 사용자가 직접 입력한다. subscriptions 테이블에 '직접 입력(MANUAL)' 행으로 저장하고, null이면 지운다
    @Transactional
    public void setAmount(User user, String name, BigDecimal amount) {
        Subscription row = manualRow(user, name);
        row.setAmount(amount);
        saveOrDelete(row);
    }

    static Result compute(List<Evidence> evidence, Map<String, AiServiceClient.NormalizedName> normalized,
                          LocalDate today, PeriodicityDetector periodicity) {
        return compute(evidence, normalized, today, Map.of(), Map.of(), periodicity);
    }

    static Result compute(List<Evidence> evidence, Map<String, AiServiceClient.NormalizedName> normalized,
                          LocalDate today, Map<String, BigDecimal> edited, Map<String, LocalDate> hidden,
                          PeriodicityDetector periodicity) {
        Map<String, List<Evidence>> groups = new LinkedHashMap<>();
        for (Evidence e : evidence) {
            groups.computeIfAbsent(nameOf(e.rawName(), normalized), k -> new ArrayList<>()).add(e);
        }
        Map<String, String> mergedInto = mergeSamePayments(groups, normalized);

        // 묶음마다 같은 결제를 한 번으로 센 결제 날짜를 모아 한 번에 주기를 판별한다(결제가 2건 이상인 묶음만)
        Map<String, List<Evidence>> paidByGroup = new LinkedHashMap<>();
        groups.forEach((name, list) -> paidByGroup.put(name, distinctPaid(list)));
        List<AiServiceClient.PaymentSeries> series = paidByGroup.entrySet().stream()
                .filter(e -> e.getValue().size() >= 2)
                .map(e -> new AiServiceClient.PaymentSeries(e.getKey(), e.getValue().stream().map(Evidence::date).toList()))
                .toList();
        Map<String, AiServiceClient.Periodicity> cycles = series.isEmpty() ? Map.of()
                : periodicity.apply(series).stream().collect(Collectors.toMap(AiServiceClient.Periodicity::key,
                Function.identity(), (a, b) -> a));

        List<Candidate> candidates = new ArrayList<>();
        List<Candidate> hiddenCandidates = new ArrayList<>();
        for (Map.Entry<String, List<Evidence>> group : groups.entrySet()) {
            String name = group.getKey();
            Candidate c = toCandidate(name, group.getValue(), paidByGroup.get(name), cycles.get(name), normalized,
                    today, edited.get(name));
            if (c.confidence() < MIN_CONFIDENCE) {
                continue;
            }
            // 숨긴 뒤에 새 결제가 들어왔으면(재구독 등) 다시 보여준다
            LocalDate hiddenOn = hidden.get(c.name());
            if (hiddenOn != null && (c.lastPaidOn() == null || !c.lastPaidOn().isAfter(hiddenOn))) {
                hiddenCandidates.add(c);
            } else {
                candidates.add(c);
            }
        }
        // 이용 중인 구독을 먼저, 그 안에서는 신뢰도 높은 순
        Comparator<Candidate> order = Comparator.comparing(Candidate::status)
                .thenComparing(Comparator.comparingInt(Candidate::confidence).reversed())
                .thenComparing(Candidate::name);
        candidates.sort(order);
        hiddenCandidates.sort(order);

        // 정규화 전/후 비교 표: 원래 이름별 건수와 출처
        Map<String, List<Evidence>> byRaw = evidence.stream()
                .collect(Collectors.groupingBy(Evidence::rawName, LinkedHashMap::new, Collectors.toList()));
        List<NormalizationRow> rows = new ArrayList<>();
        byRaw.forEach((raw, list) -> {
            AiServiceClient.NormalizedName n = normalized.get(raw);
            String name = nameOf(raw, normalized);
            String target = mergedInto.get(name);
            rows.add(new NormalizationRow(raw, target != null ? target : name, n == null ? null : n.category(),
                    target != null ? "payment" : n == null ? "cleaned" : n.method(), list.size(), sourcesOf(list)));
        });
        rows.sort(Comparator.comparing(NormalizationRow::normalized).thenComparing(NormalizationRow::raw));
        return new Result(candidates, hiddenCandidates, rows);
    }

    // 같은 결제가 서로 다른 이름으로 들어온 경우(예: Apple 영수증의 "카카오톡 톡클라우드"와 카카오 메일의 "카카오 My")
    // 사전에 없는 묶음의 결제 금액이 모두 사전에 있는 다른 묶음의 금액과 같고, 결제가 하나 이상 같은 날(±1일)에 겹치면
    // 그쪽으로 합친다. 한쪽 메일이 일부 달에만 있거나(첫 영수증 누락 등) App Store처럼 결제일이 하루씩 흔들려도 묶이도록
    // '전부 일치' 대신 '하나 이상 겹침'을 쓴다. 후보가 여럿이면 가장 많이 겹치는 묶음을 고른다.
    // 앱마켓 결제(App Store·Google Play)도 같은 방식으로 합치고, 겹치는 결제가 없으면 주기 이어짐으로 한 번 더 찾는다
    private static Map<String, String> mergeSamePayments(Map<String, List<Evidence>> groups,
                                                         Map<String, AiServiceClient.NormalizedName> normalized) {
        Map<String, String> mergedInto = new HashMap<>();
        List<String> names = new ArrayList<>(groups.keySet());
        for (String small : names) {
            List<Evidence> smallList = groups.get(small);
            if (smallList == null || (isDictionary(smallList, normalized) && !isStore(smallList, normalized))) {
                continue;
            }
            // 금액을 모르는 결제만 있으면 날짜만으로는 같은 결제라고 보기 어려워 합치지 않는다
            List<Evidence> smallPaid = paidOf(smallList).stream().filter(e -> e.amount() != null).toList();
            if (smallPaid.isEmpty()) {
                continue;
            }
            String best = null;
            long bestOverlap = 0;
            for (String big : names) {
                List<Evidence> bigList = groups.get(big);
                if (big.equals(small) || bigList == null || !isDictionary(bigList, normalized)
                        || isStore(bigList, normalized)) {
                    continue;
                }
                List<Evidence> bigPaid = paidOf(bigList);
                boolean sameAmounts = smallPaid.stream().allMatch(s -> bigPaid.stream()
                        .anyMatch(b -> b.amount() != null && s.amount().compareTo(b.amount()) == 0));
                long overlap = smallPaid.stream()
                        .filter(s -> bigPaid.stream().anyMatch(b -> samePayment(s, b))).count();
                if (sameAmounts && overlap > bestOverlap) {
                    best = big;
                    bestOverlap = overlap;
                }
            }
            if (best != null) {
                groups.get(best).addAll(smallList);
                groups.remove(small);
                mergedInto.put(small, best);
            }
        }
        mergeStorePayments(groups, normalized, mergedInto);
        return mergedInto;
    }

    // 앱마켓 대리 결제(카카오페이 영수증의 "App Store & Apple Music: 구입 항목", 카드 명세서의 "APPLE.COM/BILL")는
    // 어떤 앱의 결제인지 적혀 있지 않다. 첫 결제만 Apple 영수증(톡클라우드)이 오고 다음 달부터 카카오페이 영수증이 오는 경우처럼
    // 결제 날짜가 겹치지 않아도, 금액이 모두 같고 두 묶음의 결제를 합치면 매월 간격으로 이어지는 사전 구독이 '하나뿐'이면 그쪽으로 합친다.
    // 같은 조건의 구독이 둘 이상이면(같은 금액 구독 여러 개) 애매하므로 합치지 않고 '서비스 미확인'으로 남긴다.
    // 사전에 없는 일반 가게는 이 규칙에 쓰지 않는다(해지한 구독과 같은 금액의 다른 결제를 잘못 잇지 않도록)
    private static void mergeStorePayments(Map<String, List<Evidence>> groups,
                                           Map<String, AiServiceClient.NormalizedName> normalized,
                                           Map<String, String> mergedInto) {
        for (String store : new ArrayList<>(groups.keySet())) {
            List<Evidence> storeList = groups.get(store);
            if (storeList == null || !isStore(storeList, normalized)) {
                continue;
            }
            // 앱마켓 하나로 여러 앱을 결제하므로(같은 날 iCloud 1,100원·톡클라우드 2,900원) 금액별로 나눠 따로 찾는다
            Map<BigDecimal, List<Evidence>> byAmount = new LinkedHashMap<>();
            for (Evidence e : paidOf(storeList)) {
                if (e.amount() != null) {
                    byAmount.computeIfAbsent(e.amount().stripTrailingZeros(), k -> new ArrayList<>()).add(e);
                }
            }
            Set<String> targets = new LinkedHashSet<>();
            for (Map.Entry<BigDecimal, List<Evidence>> part : byAmount.entrySet()) {
                String target = storeTarget(groups, normalized, store, part.getKey(), part.getValue());
                if (target != null) {
                    groups.get(target).addAll(part.getValue());
                    storeList.removeAll(part.getValue());
                    targets.add(target);
                }
            }
            if (storeList.isEmpty()) {
                groups.remove(store);
            }
            if (!targets.isEmpty()) {
                mergedInto.put(store, String.join(", ", targets));
            }
        }
    }

    // 같은 금액의 앱마켓 결제를 받을 사전 구독. 결제가 같은 날(±1일) 겹치는 구독을 먼저, 없으면 매월 이어지는 구독을 찾고,
    // 맞는 구독이 정확히 하나일 때만 고른다
    private static String storeTarget(Map<String, List<Evidence>> groups,
                                      Map<String, AiServiceClient.NormalizedName> normalized,
                                      String store, BigDecimal amount, List<Evidence> storePaid) {
        List<String> overlapping = new ArrayList<>();
        List<String> chained = new ArrayList<>();
        for (Map.Entry<String, List<Evidence>> entry : groups.entrySet()) {
            List<Evidence> bigList = entry.getValue();
            if (entry.getKey().equals(store) || !isDictionary(bigList, normalized) || isStore(bigList, normalized)) {
                continue;
            }
            List<Evidence> bigPaid = paidOf(bigList);
            boolean sameAmount = !bigPaid.isEmpty()
                    && bigPaid.stream().allMatch(e -> e.amount() != null && e.amount().compareTo(amount) == 0);
            if (!sameAmount) {
                continue;
            }
            if (storePaid.stream().anyMatch(s -> bigPaid.stream().anyMatch(b -> samePayment(s, b)))) {
                overlapping.add(entry.getKey());
            } else if (monthlyChain(bigPaid, storePaid)) {
                chained.add(entry.getKey());
            }
        }
        List<String> matches = overlapping.isEmpty() ? chained : overlapping;
        return matches.size() == 1 ? matches.get(0) : null;
    }

    // 두 결제 목록을 합쳐(같은 결제는 한 번) 날짜순으로 놓았을 때 간격이 모두 한 달(26~35일)이면 하나의 월 구독으로 본다
    private static boolean monthlyChain(List<Evidence> a, List<Evidence> b) {
        List<Evidence> all = new ArrayList<>(a);
        all.addAll(b);
        List<LocalDate> dates = distinctPaid(all).stream().map(Evidence::date).sorted().toList();
        if (dates.size() < 2) {
            return false;
        }
        for (int i = 1; i < dates.size(); i++) {
            long gap = ChronoUnit.DAYS.between(dates.get(i - 1), dates.get(i));
            if (gap < 26 || gap > 35) {
                return false;
            }
        }
        return true;
    }

    static final String STORE_CATEGORY = "앱마켓";

    private static boolean isStore(List<Evidence> list, Map<String, AiServiceClient.NormalizedName> normalized) {
        return list.stream().map(e -> normalized.get(e.rawName()))
                .anyMatch(n -> n != null && STORE_CATEGORY.equals(n.category()));
    }

    private static boolean isDictionary(List<Evidence> list, Map<String, AiServiceClient.NormalizedName> normalized) {
        return list.stream().map(e -> normalized.get(e.rawName()))
                .anyMatch(n -> n != null && "dictionary".equals(n.method()));
    }

    // 금액을 모르는 영수증("이용료가 결제되었습니다")도 결제로 센다
    private static List<Evidence> paidOf(List<Evidence> list) {
        return list.stream().filter(e -> e.kind() == Kind.PAID && e.date() != null).toList();
    }

    // 날짜가 ±1일 안이고, 둘 다 금액이 있으면 금액도 같아야 같은 결제
    private static boolean samePayment(Evidence a, Evidence b) {
        boolean amountMatches = a.amount() == null || b.amount() == null || a.amount().compareTo(b.amount()) == 0;
        return amountMatches && Math.abs(ChronoUnit.DAYS.between(a.date(), b.date())) <= 1;
    }

    private static String nameOf(String raw, Map<String, AiServiceClient.NormalizedName> normalized) {
        AiServiceClient.NormalizedName n = normalized.get(raw);
        return n == null || n.normalized() == null ? raw : n.normalized();
    }

    private static List<Source> sourcesOf(List<Evidence> list) {
        return list.stream().map(Evidence::source).distinct().sorted().toList();
    }

    // 같은 결제가 메일 영수증과 CSV에 함께 있으면 한 번으로 센다(같은 금액, 날짜 ±1일). 최근 결제가 앞에 온다
    private static List<Evidence> distinctPaid(List<Evidence> list) {
        List<Evidence> paid = new ArrayList<>();
        paidOf(list).stream().sorted(Comparator.comparing(Evidence::date).reversed()).forEach(e -> {
            if (paid.stream().noneMatch(p -> samePayment(p, e))) {
                paid.add(e);
            }
        });
        return paid;
    }

    private static final Map<String, String> CYCLE_LABEL = Map.of(
            "WEEKLY", "매주", "MONTHLY", "매월", "QUARTERLY", "3개월마다", "YEARLY", "매년");

    // 주기 한 번만큼 날짜를 미룬다. 주기를 모르면 월 단위로 가정한다
    static LocalDate step(LocalDate date, String cycle) {
        if (cycle == null) {
            return date.plusMonths(1);
        }
        return switch (cycle) {
            case "WEEKLY" -> date.plusWeeks(1);
            case "QUARTERLY" -> date.plusMonths(3);
            case "YEARLY" -> date.plusYears(1);
            default -> date.plusMonths(1);
        };
    }

    // 금액을 한 달 기준으로 바꾼다(연간 결제는 12로 나누는 식). 주기를 모르면 월 결제로 본다
    static BigDecimal monthly(BigDecimal amount, String currency, String cycle) {
        if (amount == null) {
            return null;
        }
        BigDecimal value = cycle == null ? amount : switch (cycle) {
            case "WEEKLY" -> amount.multiply(BigDecimal.valueOf(52)).divide(BigDecimal.valueOf(12), 4, RoundingMode.HALF_UP);
            case "QUARTERLY" -> amount.divide(BigDecimal.valueOf(3), 4, RoundingMode.HALF_UP);
            case "YEARLY" -> amount.divide(BigDecimal.valueOf(12), 4, RoundingMode.HALF_UP);
            default -> amount;
        };
        return value.setScale("KRW".equals(currency) ? 0 : 2, RoundingMode.HALF_UP);
    }

    private static Candidate toCandidate(String name, List<Evidence> list, List<Evidence> paid,
                                         AiServiceClient.Periodicity periodicity,
                                         Map<String, AiServiceClient.NormalizedName> normalized, LocalDate today,
                                         BigDecimal editedAmount) {
        List<AiServiceClient.NormalizedName> infos = list.stream().map(e -> normalized.get(e.rawName()))
                .filter(Objects::nonNull).toList();
        boolean dictionarySubscription = infos.stream().anyMatch(AiServiceClient.NormalizedName::subscription);
        // 앱마켓 결제가 합쳐진 구독은 실제 서비스의 카테고리를 쓴다(앱마켓 결제만 있으면 '앱마켓')
        String category = infos.stream().map(AiServiceClient.NormalizedName::category).filter(Objects::nonNull)
                .min(Comparator.comparing(STORE_CATEGORY::equals)).orElse(null);

        Optional<Evidence> latest = paid.stream().findFirst();
        // 금액은 가장 최근에 금액이 적힌 결제 기준(금액 없는 영수증은 건너뜀)
        Optional<Evidence> latestWithAmount = paid.stream().filter(e -> e.amount() != null).findFirst();
        long sameAmountMonths = latestWithAmount.map(l -> paid.stream()
                .filter(e -> e.amount() != null && e.amount().compareTo(l.amount()) == 0)
                .map(e -> YearMonth.from(e.date())).distinct().count()).orElse(0L);
        long withAmount = paid.stream().filter(e -> e.amount() != null).count();
        long sameAmountPayments = latestWithAmount.map(l -> paid.stream()
                .filter(e -> e.amount() != null && e.amount().compareTo(l.amount()) == 0).count()).orElse(0L);
        LocalDate lastPaidOn = latest.map(Evidence::date).orElse(null);
        String cycle = periodicity == null ? null : periodicity.cycle();

        // 해지: 마지막 결제 이후(또는 결제 기록 없이)의 해지 메일만 유효하다(해지 후 다시 결제했으면 이용 중)
        Optional<LocalDate> cancelledOn = list.stream().filter(e -> e.kind() == Kind.CANCELLED)
                .map(Evidence::nextBillingOn).filter(Objects::nonNull).max(Comparator.naturalOrder())
                .filter(d -> lastPaidOn == null || !d.isBefore(lastPaidOn));
        Status status = cancelledOn.map(d -> d.isBefore(today) ? Status.CANCELLED : Status.CANCELLING)
                .orElse(Status.ACTIVE);

        // 결제 예고: 마지막 결제보다 뒤이고 아직 오지 않은 예정일만 보여준다(이미 지난 예고는 근거로만 쓴다)
        List<Evidence> scheduledAll = list.stream().filter(e -> e.kind() == Kind.SCHEDULED).toList();
        Optional<Evidence> upcoming = scheduledAll.stream()
                .filter(e -> e.nextBillingOn() != null && !e.nextBillingOn().isBefore(today)
                        && (lastPaidOn == null || e.nextBillingOn().isAfter(lastPaidOn)))
                .min(Comparator.comparing(Evidence::nextBillingOn));
        Optional<LocalDate> mailNext = list.stream().filter(e -> e.kind() != Kind.CANCELLED)
                .map(Evidence::nextBillingOn).filter(Objects::nonNull).max(Comparator.naturalOrder());

        // 감지 신뢰도(0~100): 근거마다 점수를 더한다
        int score = 0;
        List<String> reasons = new ArrayList<>();
        if (dictionarySubscription) {
            score += 40;
            reasons.add("구독 서비스 사전에 있음");
        }
        boolean cancelMail = list.stream().anyMatch(e -> e.kind() == Kind.CANCELLED);
        if (mailNext.isPresent() || cancelMail) {
            score += 30;
            reasons.add(cancelMail ? "구독 해지 메일" : !scheduledAll.isEmpty() ? "결제 예고 메일" : "메일에 다음 결제일");
        }
        // 결제 주기(ai-service): 간격이 일정해도 금액이 매번 다르면(자주 가는 가게 등) 점수를 적게 준다.
        // 사전에 있는 구독이거나, 금액이 적힌 결제의 절반 넘게 같은 금액이거나, 금액을 모르는 영수증이면 정기결제로 본다
        if (cycle != null) {
            boolean steadyAmount = dictionarySubscription || withAmount == 0 || sameAmountPayments * 2 > withAmount;
            String label = CYCLE_LABEL.getOrDefault(cycle, cycle);
            long days = Math.round(periodicity.intervalDays());
            if (!steadyAmount) {
                score += 20;
                reasons.add(label + " 간격으로 결제됐지만 금액이 매번 다름");
            } else if (periodicity.intervals() >= 2) {
                score += 50;
                reasons.add(label + " 결제 주기 (간격 약 " + days + "일, " + periodicity.intervals() + "번 중 "
                        + periodicity.matched() + "번 일치)");
            } else {
                score += 40;
                reasons.add("결제 간격 " + days + "일 → " + label + " 결제로 보임");
            }
        }
        if (sameAmountMonths >= 2) {
            score += 10;
            reasons.add("같은 금액 반복");
        }
        boolean storeMerged = infos.stream().anyMatch(n -> STORE_CATEGORY.equals(n.category()))
                && infos.stream().anyMatch(n -> n.category() != null && !STORE_CATEGORY.equals(n.category()));
        if (storeMerged) {
            reasons.add("앱마켓(App Store·Google Play) 결제를 같은 금액·주기의 이 구독으로 연결");
        }
        int confidence = Math.min(score, 99);

        // 다음 결제일: 메일에 적힌 날짜를 먼저 쓰고, 없으면 판별한 주기로 예측한다(주기를 모르는 사전 구독은 월 단위 가정).
        // 날짜가 이미 지났으면 오늘 이후가 될 때까지 한 주기씩 미루고 '예상'으로 표시한다. 해지했으면 없음
        LocalDate next = null;
        boolean estimated = false;
        if (status == Status.ACTIVE) {
            next = mailNext.orElse(null);
            if (next == null && latest.isPresent() && (cycle != null || dictionarySubscription)) {
                next = periodicity != null && periodicity.nextOn() != null ? periodicity.nextOn()
                        : step(lastPaidOn, cycle);
                estimated = true;
            }
            while (next != null && next.isBefore(today)) {
                next = step(next, cycle);
                estimated = true;
            }
        }

        // 금액은 실제로 결제된 것만. 예고 메일만 있는 서비스는 scheduledAmount(예정 금액)로만 보여준다
        // 사용자가 직접 입력한 금액이 있으면 그것을 쓴다
        String currency = latestWithAmount.map(Evidence::currency)
                .orElse(scheduledAll.stream().map(Evidence::currency).filter(Objects::nonNull).findFirst().orElse(null));
        BigDecimal amount = editedAmount != null ? editedAmount : latestWithAmount.map(Evidence::amount).orElse(null);
        if (editedAmount != null && currency == null) {
            currency = "KRW";
        }
        return new Candidate(name, category, status, cancelledOn.orElse(null), amount, editedAmount != null,
                currency, lastPaidOn, next, estimated,
                status == Status.ACTIVE ? upcoming.map(Evidence::amount).orElse(null) : null,
                status == Status.ACTIVE ? upcoming.map(Evidence::nextBillingOn).orElse(null) : null,
                confidence, reasons, sourcesOf(list), paid.size(),
                list.stream().map(Evidence::rawName).distinct().toList(),
                cycle, periodicity == null ? null : periodicity.intervalDays(), monthly(amount, currency, cycle),
                paid.stream().map(e -> new Payment(e.date(), e.amount(), e.currency(), e.source())).toList());
    }
}
