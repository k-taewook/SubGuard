package com.subguard.backend.chat;

import com.subguard.backend.ai.AiServiceUnavailableException;
import com.subguard.backend.chat.SubscriptionCommand.Action;
import com.subguard.backend.domain.User;
import com.subguard.backend.subscription.SubscriptionCandidateService;
import com.subguard.backend.subscription.SubscriptionCandidateService.Candidate;
import com.subguard.backend.subscription.SubscriptionCandidateService.Payment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

// 챗봇 명령 처리(Spring AI 수업 4주차: Few-shot 예시 + .entity()로 구조화 출력, Step-back 프롬프트)
@Service
public class CommandService {

    private static final Logger log = LoggerFactory.getLogger(CommandService.class);
    private static final NumberFormat NUMBER = NumberFormat.getNumberInstance(Locale.KOREA);

    // Few-shot: 문장 → JSON 예시를 몇 개 보여 주면 모델이 같은 형식·규칙으로 바꾼다
    static final String PARSE_SYSTEM = """
            너는 SubGuard 사용자의 문장을 구독 관리 명령으로 바꾸는 변환기야.
            action은 다음 중 하나야.
            - ADD: 새 구독 등록
            - CHANGE_AMOUNT: 이미 있는 구독의 금액 변경
            - HIDE: 구독 목록에서 숨기기·삭제
            - ADVICE: 특정 구독을 계속 쓸지, 해지할지 상담
            - QUESTION: 위 어느 것도 아닌 일반 질문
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

            [내 구독 이름]
            %s
            """;

    // 챗봇 응답 한 건. 명령이면 command(확인 카드), 상담이면 background(Step-back 1단계)와 answer
    public record ChatReply(String answer, String background, SubscriptionCommand command) {
    }

    private final ChatClient chatClient;
    private final ChatService chatService;
    private final SubscriptionCandidateService candidateService;

    public CommandService(ChatClient.Builder chatClientBuilder, ChatService chatService,
                          SubscriptionCandidateService candidateService) {
        this.chatClient = chatClientBuilder.build();
        this.chatService = chatService;
        this.candidateService = candidateService;
    }

    public ChatReply handle(User user, String message) {
        List<Candidate> candidates = candidates(user);
        SubscriptionCommand command = parse(message, candidates);
        log.info("챗봇 명령 변환: action={}", command.action());
        return switch (command.action()) {
            case QUESTION -> new ChatReply(chatService.chat(message), null, null);
            case ADVICE -> advice(command.serviceName(), find(candidates, command.serviceName()));
            default -> new ChatReply(null, null, command);
        };
    }

    // .entity(): 응답 형식(JSON 스키마) 지시를 프롬프트에 붙이고, 받은 JSON을 SubscriptionCommand로 바꿔 준다
    SubscriptionCommand parse(String message, List<Candidate> candidates) {
        String names = candidates.isEmpty() ? "(없음)"
                : String.join(", ", candidates.stream().map(Candidate::name).toList());
        SubscriptionCommand command = chatClient.prompt()
                // .system(문자열)은 {}를 템플릿 변수로 볼 수 있어, JSON 예시가 든 글은 SystemMessage로 그대로 넣는다
                .messages(new SystemMessage(PARSE_SYSTEM.formatted(names)))
                .user(message)
                .call()
                .entity(SubscriptionCommand.class);
        if (command == null || command.action() == null) {
            return new SubscriptionCommand(Action.QUESTION, null, null, null, null, null);
        }
        return command;
    }

    // 확인 카드에서 "실행"을 눌렀을 때. 이름은 내 구독 목록의 이름과 맞춰서 저장한다
    public String apply(User user, SubscriptionCommand command) {
        if (command.action() == Action.ADD) {
            throw new CommandException("새 구독 직접 등록은 아직 없어요. 캘린더 수동 등록(12주차)이 생기면 연결할게요.");
        }
        Candidate target = find(candidates(user), command.serviceName())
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

    // Step-back: 바로 답하지 않고 1) 판단 기준(배경)을 먼저 만들게 한 뒤 2) 그 기준과 내 데이터로 답하게 한다
    ChatReply advice(String serviceName, Optional<Candidate> candidate) {
        String background = chatClient.prompt()
                .user("구독 서비스를 계속 쓸지 해지할지 판단할 때 따져 봐야 할 일반적인 기준만 '-' 목록 5개 이내로 짧게 정리해 줘. "
                        + "특정 서비스 이야기는 하지 마.")
                .call()
                .content();
        String data = candidate.map(CommandService::describe)
                .orElse(serviceName + ": 내 구독 목록에서 찾지 못함(결제 기록 없음)");
        String answer = chatClient.prompt()
                .user("판단 기준:\n" + background + "\n\n내 구독 데이터:\n" + data
                        + "\n\n위 기준과 데이터만 근거로 '" + serviceName + "'을(를) 계속 쓸지 한국어로 짧게 조언해 줘. "
                        + "데이터에 없는 사용 빈도는 지어내지 말고 사용자에게 스스로 확인해 보라고 해 줘. "
                        + "채팅 화면은 마크다운을 그리지 못하니 **, #, 표 없이 써 줘.")
                .call()
                .content();
        return new ChatReply(answer, background, null);
    }

    static String describe(Candidate c) {
        StringBuilder sb = new StringBuilder(c.name());
        if (c.category() != null) sb.append(" (").append(c.category()).append(')');
        sb.append(", 상태 ").append(c.status());
        if (c.amount() != null) sb.append(", 금액 ").append(NUMBER.format(c.amount())).append(' ').append(c.currency());
        if (c.cycle() != null) sb.append(", 주기 ").append(c.cycle());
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

    private List<Candidate> candidates(User user) {
        try {
            return candidateService.candidates(user).candidates();
        } catch (AiServiceUnavailableException e) {
            return List.of();
        }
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
