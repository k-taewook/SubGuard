package com.subguard.backend.chat;

import com.subguard.backend.chat.SubscriptionCommand.Action;
import com.subguard.backend.chat.advisor.MaskingAdvisor;
import com.subguard.backend.chat.advisor.MaxCharLengthAdvisor;
import com.subguard.backend.config.ChatClientConfig;
import com.subguard.backend.domain.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

// AI 챗봇 한 번의 대화(13주차: Spring AI 수업 1~5·7주차를 합침).
// 1) 민감한 단어면 LLM을 부르지 않고 안내(7주차 SafeGuard) 2) 문장을 명령으로 바꿔 보고(4주차 구조화 출력)
// 3-1) 등록·금액 변경·숨김이면 확인 카드 3-2) "계속 쓸까?"면 Step-back 상담
// 3-3) 그 밖의 질문이면 내 구독 데이터(3주차)와 벡터 DB에서 찾은 자료(5주차 RAG)로, 고른 말투로 실시간 답변(2주차)
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    // 메일 템플릿이 이름 자리에 쓰는 표시. 이름은 LLM(외부 Groq)에 보내지 않고 답을 받은 뒤 여기서 채운다
    static final String NAME_PLACEHOLDER = "[이름]";

    // kind: blocked(민감한 요청이라 막음), command(확인 카드), advice(Step-back 상담), answer(질문 답변)
    // firstBillingOn: 새 구독 등록 명령의 첫 결제일 미리보기, background: Step-back 1단계 판단 기준
    // sources·referencesAvailable: RAG로 찾은 자료와 검색 가능 여부, dataAvailable: 내 구독 데이터를 읽었는지
    // masked: LLM에 보내기 전에 가린 민감 정보 종류와 개수
    public record Meta(String kind, SubscriptionCommand command, LocalDate firstBillingOn, String background,
                       List<RagService.Source> sources, boolean referencesAvailable, boolean dataAvailable,
                       Map<String, Integer> masked) {
    }

    // 화면에 먼저 보낼 정보(meta)와 실시간으로 흘려보낼 답변 조각(answer)
    public record Turn(Meta meta, Flux<String> answer) {
    }

    private final ChatClient chatClient;
    private final MyDataService myDataService;
    private final CommandService commandService;
    private final RagService ragService;

    public ChatService(ChatClient chatClient, MyDataService myDataService, CommandService commandService,
                       RagService ragService) {
        this.chatClient = chatClient;
        this.myDataService = myDataService;
        this.commandService = commandService;
        this.ragService = ragService;
    }

    public Turn turn(User user, Persona persona, String message, Integer maxCharLength) {
        Map<String, Integer> masked = MaskingAdvisor.mask(message).counts();
        if (ChatClientConfig.sensitive(message)) {
            return new Turn(new Meta("blocked", null, null, null, List.of(), true, true, masked),
                    Flux.just(ChatClientConfig.BLOCKED_ANSWER));
        }
        LocalDate today = LocalDate.now(KST);
        MyDataService.MyData data = myDataService.snapshot(user);
        SubscriptionCommand command = commandService.parse(message, data.candidates());
        log.info("챗봇 명령 변환: action={}", command.action());
        return switch (command.action()) {
            case ADD, CHANGE_AMOUNT, HIDE -> new Turn(new Meta("command", command,
                    command.action() == Action.ADD ? CommandService.firstBillingOn(command.billingDay(), today) : null,
                    null, List.of(), true, data.available(), masked), Flux.empty());
            case ADVICE -> {
                String background = commandService.background();
                yield new Turn(new Meta("advice", command, null, background, List.of(), true, data.available(), masked),
                        commandService.advice(command.serviceName(),
                                CommandService.find(data.candidates(), command.serviceName()), background));
            }
            default -> {
                RagService.Found found = ragService.search(user, message, data.candidates(), data.available());
                Flux<String> answer = chatClient.prompt()
                        .messages(ChatPrompts.chatSystem(persona, data.text(), RagService.references(found), today))
                        .user(message)
                        .advisors(a -> {
                            if (maxCharLength != null) a.param(MaxCharLengthAdvisor.MAX_CHAR_LENGTH, maxCharLength);
                        })
                        .stream()
                        .content();
                yield new Turn(new Meta("answer", null, null, null, found.sources(), found.available(),
                        data.available(), masked), answer);
            }
        };
    }

    // 해지 요청 메일 초안(3주차 PromptTemplate). 최근 결제는 내 데이터에서 채운다
    public String cancelMail(User user, String serviceName, String reason, String language) {
        String draft = chatClient.prompt()
                .messages(ChatPrompts.CANCEL_MAIL_SYSTEM.createMessage(),
                        ChatPrompts.cancelMailUser(serviceName, reason,
                                myDataService.lastPayment(user, serviceName), language))
                .call()
                .content();
        return fillName(draft, user.getName());
    }

    static String fillName(String draft, String name) {
        if (draft == null) return "";
        return draft.replace(NAME_PLACEHOLDER, name == null || name.isBlank() ? "고객" : name);
    }
}
