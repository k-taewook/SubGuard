package com.subguard.backend.chat;

import com.subguard.backend.chat.SubscriptionCommand.Action;
import com.subguard.backend.domain.Subscription;
import com.subguard.backend.domain.User;
import com.subguard.backend.subscription.SubscriptionCandidateService;
import com.subguard.backend.subscription.SubscriptionCandidateService.Candidate;
import com.subguard.backend.subscription.SubscriptionCandidateService.Payment;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

// 챗봇 명령 처리(Spring AI 수업 4주차: Few-shot 예시 + .entity()로 구조화 출력, Step-back 프롬프트).
// 새 구독 등록(ADD)은 12주차 캘린더 직접 등록과 같은 저장을 쓴다
@Service
public class CommandService {

    private static final NumberFormat NUMBER = NumberFormat.getNumberInstance(Locale.KOREA);
    private static final Map<SubscriptionCommand.Cycle, String> CYCLE_LABEL = Map.of(
            SubscriptionCommand.Cycle.WEEKLY, "매주", SubscriptionCommand.Cycle.MONTHLY, "매월",
            SubscriptionCommand.Cycle.QUARTERLY, "3개월마다", SubscriptionCommand.Cycle.YEARLY, "매년");

    // Few-shot: 문장 → JSON 예시를 몇 개 보여 주면 모델이 같은 형식·규칙으로 바꾼다
    static final String PARSE_SYSTEM = """
            너는 SubGuard 사용자의 문장을 구독 관리 명령으로 바꾸는 변환기야.
            action은 다음 중 하나야.
            - ADD: 새 구독 등록(또는 구독의 금액·주기·결제일을 정해서 등록)
            - CHANGE_AMOUNT: 이미 있는 구독의 금액만 변경
            - HIDE: 구독 목록에서 숨기기·삭제
            - ADVICE: 특정 구독을 계속 쓸지, 해지할지 상담
            - QUESTION: 위 어느 것도 아닌 질문(지출 조회, 해지 방법, 다음 결제일 등)
            serviceName은 아래 [내 구독 이름] 중 같은 서비스가 있으면 그 이름을 그대로 쓰고(예: 넷플 → Netflix),
            없으면 사용자가 말한 이름을 써. 문장에 없는 값은 null로 둬. 금액은 숫자만, 통화는 KRW 또는 USD야.

            예시1: 넷플릭스 9900원 매달 15일에 추가해줘
            {"action":"ADD","serviceName":"넷플릭스","amount":9900,"currency":"KRW","cycle":"MONTHLY","billingDay":15}
            예시2: 유튜브 프리미엄 14900원으로 바꿔줘
            {"action":"CHANGE_AMOUNT","serviceName":"YouTube Premium","amount":14900,"currency":"KRW","cycle":null,"billingDay":null}
            예시3: 왓챠 목록에서 지워줘
            {"action":"HIDE","serviceName":"왓챠","amount":null,"currency":null,"cycle":null,"billingDay":null}
            예시4: 스포티파이 계속 쓰는 게 나을까?
            {"action":"ADVICE","serviceName":"Spotify","amount":null,"currency":null,"cycle":null,"billingDay":null}
            예시5: 이번 달 구독료 얼마야?
            {"action":"QUESTION","serviceName":null,"amount":null,"currency":null,"cycle":null,"billingDay":null}
            예시6: 넷플릭스 해지는 어떻게 해?
            {"action":"QUESTION","serviceName":"Netflix","amount":null,"currency":null,"cycle":null,"billingDay":null}

            [내 구독 이름]
            %s

            [이전 대화]
            %s
            바꿀 대상은 마지막 사용자 문장 하나야. 그 문장에 '그거'·'그 서비스'·'방금 거'처럼 앞에서 말한 것을 가리키는 말이 있으면
            [이전 대화]에서 그 서비스를 찾아 serviceName을 채워.
            """;

    private final ChatClient chatClient;
    private final SubscriptionCandidateService candidateService;

    public CommandService(ChatClient chatClient, SubscriptionCandidateService candidateService) {
        this.chatClient = chatClient;
        this.candidateService = candidateService;
    }

    // .entity(): 응답 형식(JSON 스키마) 지시를 프롬프트에 붙이고, 받은 JSON을 SubscriptionCommand로 바꿔 준다
    // history: 이전 대화를 줄글로 정리한 것("그거 숨겨줘"의 '그거'를 찾는 데 쓴다)
    SubscriptionCommand parse(String message, List<Candidate> candidates, String history) {
        String names = candidates.isEmpty() ? "(없음)"
                : String.join(", ", candidates.stream().map(Candidate::name).toList());
        SubscriptionCommand command = chatClient.prompt()
                // .system(문자열)은 {}를 템플릿 변수로 볼 수 있어, JSON 예시가 든 글은 SystemMessage로 그대로 넣는다
                .messages(new SystemMessage(PARSE_SYSTEM.formatted(names, history)))
                .user(message)
                .call()
                .entity(SubscriptionCommand.class);
        if (command == null || command.action() == null) {
            return new SubscriptionCommand(Action.QUESTION, null, null, null, null, null);
        }
        return command;
    }

    // 확인 카드에서 "실행"을 눌렀을 때. 이름은 내 구독 목록의 이름과 맞춰서 저장한다
    public String apply(User user, SubscriptionCommand command, LocalDate today) {
        if (command.action() == Action.ADD) {
            return add(user, command, today);
        }
        Candidate target = find(candidateService.candidates(user).candidates(), command.serviceName())
                .orElseThrow(() -> new CommandException("'" + command.serviceName() + "' 구독을 내 구독 목록에서 찾지 못했어요."));
        return switch (command.action()) {
            case CHANGE_AMOUNT -> {
                if (command.amount() == null || command.amount().signum() < 0) {
                    throw new CommandException("바꿀 금액을 알려 주세요.");
                }
                candidateService.setAmount(user, target.name(), command.amount());
                yield target.name() + " 금액을 " + NUMBER.format(command.amount()) + "원으로 바꿨어요.";
            }
            case HIDE -> {
                candidateService.setHidden(user, target.name(), true);
                yield target.name() + "을(를) 구독 목록에서 숨겼어요. 구독 목록 화면에서 다시 보이게 할 수 있어요.";
            }
            default -> throw new CommandException("실행할 수 있는 명령이 아니에요.");
        };
    }

    // 새 구독 등록: 캘린더 직접 등록과 같다(이름 정규화, 같은 이름의 감지된 구독과 합침). 결제일이 없으면 오늘부터
    private String add(User user, SubscriptionCommand command, LocalDate today) {
        if (command.serviceName() == null || command.serviceName().isBlank()) {
            throw new CommandException("등록할 서비스 이름을 알려 주세요.");
        }
        if (command.amount() == null || command.amount().signum() < 0) {
            throw new CommandException("등록할 금액을 알려 주세요.");
        }
        if (command.currency() != null && !"KRW".equals(command.currency())) {
            throw new CommandException("직접 등록은 원화(원) 금액만 할 수 있어요.");
        }
        SubscriptionCommand.Cycle cycle = command.cycle() != null ? command.cycle() : SubscriptionCommand.Cycle.MONTHLY;
        LocalDate first = firstBillingOn(command.billingDay(), today);
        String saved = candidateService.register(user, null, command.serviceName().strip(), command.amount(),
                Subscription.BillingCycle.valueOf(cycle.name()), first, null);
        return saved + "을(를) " + CYCLE_LABEL.get(cycle) + " " + NUMBER.format(command.amount()) + "원으로 등록했어요. "
                + "첫 결제일은 " + first + "이고, 캘린더 화면에서 보거나 고칠 수 있어요.";
    }

    // "매달 15일"의 첫 결제일: 이번 달 15일이 아직 안 지났으면 이번 달, 지났으면 다음 달(그달에 없는 날이면 말일)
    static LocalDate firstBillingOn(Integer billingDay, LocalDate today) {
        if (billingDay == null || billingDay < 1 || billingDay > 31) {
            return today;
        }
        LocalDate thisMonth = today.withDayOfMonth(Math.min(billingDay, today.lengthOfMonth()));
        if (!thisMonth.isBefore(today)) {
            return thisMonth;
        }
        LocalDate next = today.plusMonths(1);
        return next.withDayOfMonth(Math.min(billingDay, next.lengthOfMonth()));
    }

    // Step-back 1단계: 바로 답하지 않고 판단 기준(배경)을 먼저 만든다
    String background() {
        return chatClient.prompt()
                .user("구독 서비스를 계속 쓸지 해지할지 판단할 때 따져 봐야 할 일반적인 기준만 '-' 목록 5개 이내로 짧게 정리해 줘. "
                        + "특정 서비스 이야기는 하지 말고, 마크다운 굵은 글씨(**)는 쓰지 마.")
                .call()
                .content();
    }

    // Step-back 2단계: 그 기준과 내 데이터로 답한다(답은 실시간으로 흘려보낸다)
    Flux<String> advice(String serviceName, Optional<Candidate> candidate, String background) {
        String data = candidate.map(CommandService::describe)
                .orElse(serviceName + ": 내 구독 목록에서 찾지 못함(결제 기록 없음)");
        return chatClient.prompt()
                .user("판단 기준:\n" + background + "\n\n내 구독 데이터:\n" + data
                        + "\n\n위 기준과 데이터만 근거로 '" + serviceName + "'을(를) 계속 쓸지 한국어로 짧게 조언해 줘. "
                        + "이용 빈도가 데이터에 없으면 지어내지 말고 사용자에게 스스로 확인해 보라고 해 줘. "
                        + "채팅 화면은 마크다운을 그리지 못하니 **, #, 표 없이 써 줘.")
                .stream()
                .content();
    }

    static String describe(Candidate c) {
        StringBuilder sb = new StringBuilder(c.name());
        if (c.category() != null) sb.append(" (").append(c.category()).append(')');
        sb.append(", 상태 ").append(c.status());
        if (c.amount() != null) sb.append(", 금액 ").append(MyDataService.money(c.amount(), c.currency()));
        if (c.cycle() != null) sb.append(", 주기 ").append(c.cycle());
        if (c.usage() != null) sb.append(", 사용자가 표시한 이용 빈도 ").append(c.usage());
        sb.append(", 결제 ").append(c.paymentCount()).append("회");
        List<Payment> paid = c.payments().stream().filter(p -> p.date() != null).toList();
        if (!paid.isEmpty()) {
            sb.append(", 첫 결제 ").append(paid.get(paid.size() - 1).date())
                    .append(", 마지막 결제 ").append(paid.get(0).date());
            BigDecimal total = paid.stream().map(Payment::amount).filter(a -> a != null)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            sb.append(", 지금까지 낸 금액 ").append(NUMBER.format(total));
        }
        return sb.toString();
    }

    static Optional<Candidate> find(List<Candidate> candidates, String name) {
        if (name == null) return Optional.empty();
        String key = name.replace(" ", "").toLowerCase(Locale.ROOT);
        return candidates.stream()
                .filter(c -> c.name().replace(" ", "").toLowerCase(Locale.ROOT).equals(key))
                .findFirst();
    }

    // 사용자에게 그대로 보여 줄 수 있는 명령 실행 실패
    public static class CommandException extends RuntimeException {
        public CommandException(String message) {
            super(message);
        }
    }
}
