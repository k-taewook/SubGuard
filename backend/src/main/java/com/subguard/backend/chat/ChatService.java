package com.subguard.backend.chat;

import com.subguard.backend.chat.SubscriptionCommand.Action;
import com.subguard.backend.chat.advisor.MaskingAdvisor;
import com.subguard.backend.chat.advisor.MaxCharLengthAdvisor;
import com.subguard.backend.config.ChatClientConfig;
import com.subguard.backend.domain.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

// AI 챗봇 한 번의 대화(13주차: Spring AI 수업 1~5·7주차를 합침).
// 1) 민감한 단어면 LLM을 부르지 않고 안내(7주차 SafeGuard) 2) 문장을 명령으로 바꿔 보고(4주차 구조화 출력)
// 3-1) 등록·금액 변경·숨김이면 확인 카드 3-2) "계속 쓸까?"면 Step-back 상담
// 3-3) 그 밖의 질문이면 내 구독 데이터(3주차)와 벡터 DB에서 찾은 자료(5주차 RAG)로, 고른 말투로 실시간 답변(2주차)
// 최근 대화는 Chat Memory로 기억해서 "그거 해지하려면?"처럼 이어서 물을 수 있다(14주차)
// 결제 내역·6개월 추이·해지 추천·전월 대비 변동은 AI가 필요할 때 조회 도구(SubscriptionTools, Tool Calling)로 본다(14주차)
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

    // 대화 기억(Spring AI Chat Memory): 최근 메시지 10개(질문·답 5번)만 서버 메모리에 둔다. 서버를 다시 켜면 사라진다
    static final int MEMORY_MESSAGES = 10;
    // 기억해 두는 AI 답은 앞부분만(질문마다 다시 보내므로 Groq 사용량을 아낀다)
    static final int MEMORY_ANSWER_CHARS = 400;

    private final ChatClient chatClient;
    private final MyDataService myDataService;
    private final CommandService commandService;
    private final RagService ragService;
    private final SubscriptionTools subscriptionTools;
    private final ChatMemory memory = MessageWindowChatMemory.builder().maxMessages(MEMORY_MESSAGES).build();
    // 사용자별 지금 대화. 화면에서 새 대화를 시작하면(새로고침·로그아웃·'새 대화') 새 ID가 오고, 이전 대화 기억은 지운다
    private final Map<String, String> currentConversation = new ConcurrentHashMap<>();

    public ChatService(ChatClient chatClient, MyDataService myDataService, CommandService commandService,
                       RagService ragService, SubscriptionTools subscriptionTools) {
        this.chatClient = chatClient;
        this.myDataService = myDataService;
        this.commandService = commandService;
        this.ragService = ragService;
        this.subscriptionTools = subscriptionTools;
    }

    // conversationId가 없으면 이전 대화 없이 이번 질문만으로 답한다
    public Turn turn(User user, String conversationId, Persona persona, String message, Integer maxCharLength) {
        MaskingAdvisor.Masked masked = MaskingAdvisor.mask(message);
        if (ChatClientConfig.sensitive(message)) {
            // 막은 질문은 기억하지 않는다
            return new Turn(new Meta("blocked", null, null, null, List.of(), true, true, masked.counts()),
                    Flux.just(ChatClientConfig.BLOCKED_ANSWER));
        }
        String key = conversation(user, conversationId);
        List<Message> history = key == null ? List.of() : memory.get(key);
        LocalDate today = LocalDate.now(KST);
        MyDataService.MyData data = myDataService.snapshot(user);
        SubscriptionCommand command = commandService.parse(message, data.candidates(), historyText(history));
        log.info("챗봇 명령 변환: action={}, 이전 메시지 {}개", command.action(), history.size());
        // "뭐 끊으면 좋을까?"처럼 서비스를 정하지 않은 상담은 한 구독 상담(Step-back)이 아니라 질문으로 답한다(해지 추천 도구를 쓸 수 있게)
        Action action = command.action() == Action.ADVICE
                && (command.serviceName() == null || command.serviceName().isBlank()) ? Action.QUESTION : command.action();
        return switch (action) {
            case ADD, CHANGE_AMOUNT, HIDE -> {
                remember(key, masked.text(), "확인 카드를 보여줬어요(사용자가 '실행'을 눌러야 바뀜): " + cardSummary(command));
                yield new Turn(new Meta("command", command,
                        command.action() == Action.ADD ? CommandService.firstBillingOn(command.billingDay(), today) : null,
                        null, List.of(), true, data.available(), masked.counts()), Flux.empty());
            }
            case ADVICE -> {
                String background = commandService.background();
                yield new Turn(new Meta("advice", command, null, background, List.of(), true, data.available(),
                        masked.counts()),
                        remembering(key, masked.text(), commandService.advice(command.serviceName(),
                                CommandService.find(data.candidates(), command.serviceName()), background)));
            }
            default -> {
                // "그거 해지하려면?"처럼 서비스 이름이 이전 대화에만 있으면, 찾은 이름을 붙여 자료를 검색한다
                String query = command.serviceName() != null && !message.contains(command.serviceName())
                        ? command.serviceName() + " " + message : message;
                RagService.Found found = ragService.search(user, query, data.candidates(), data.available());
                List<Message> messages = new ArrayList<>();
                messages.add(ChatPrompts.chatSystem(persona, data.text(), RagService.references(found), today));
                messages.addAll(history);
                ChatClient.ChatClientRequestSpec request = chatClient.prompt()
                        .messages(messages)
                        .user(message)
                        .advisors(a -> {
                            if (maxCharLength != null) a.param(MaxCharLengthAdvisor.MAX_CHAR_LENGTH, maxCharLength);
                        });
                // Tool Calling: 자세한 내용은 AI가 조회 도구를 불러 본다(데이터를 못 읽었으면 도구도 쓸 수 없다)
                if (data.available()) {
                    request = request.tools(subscriptionTools)
                            .toolContext(SubscriptionTools.context(user, data.candidates()));
                }
                Flux<String> answer = request.stream().content();
                yield new Turn(new Meta("answer", null, null, null, found.sources(), found.available(),
                        data.available(), masked.counts()), remembering(key, masked.text(), answer));
            }
        };
    }

    // 확인 카드의 "실행": 결과도 기억해 두면 "방금 등록한 거 금액 바꿔줘"처럼 이어서 말할 수 있다
    public String apply(User user, String conversationId, SubscriptionCommand command, LocalDate today) {
        String result = commandService.apply(user, command, today);
        String key = conversation(user, conversationId);
        if (key != null) {
            memory.add(key, new AssistantMessage("실행 결과: " + result));
        }
        return result;
    }

    // 다른 사용자의 대화와 섞이지 않게 사용자 ID를 앞에 붙이고, 사용자마다 대화 하나만 기억한다
    private String conversation(User user, String conversationId) {
        if (conversationId == null) {
            return null;
        }
        String userKey = String.valueOf(user.getId());
        String key = userKey + ":" + conversationId;
        String previous = currentConversation.put(userKey, key);
        if (previous != null && !previous.equals(key)) {
            memory.clear(previous);
        }
        return key;
    }

    // 답이 끝까지 오면 질문(가린 글)과 답을 기억한다. 중간에 끊기거나 실패한 답은 기억하지 않는다
    private Flux<String> remembering(String key, String question, Flux<String> answer) {
        if (key == null) {
            return answer;
        }
        return Flux.defer(() -> {
            StringBuilder text = new StringBuilder();
            return answer.doOnNext(text::append).doOnComplete(() -> remember(key, question, text.toString()));
        });
    }

    private void remember(String key, String question, String answer) {
        if (key != null) {
            memory.add(key, List.of(new UserMessage(redact(question)), new AssistantMessage(forMemory(answer))));
        }
    }

    // SafeGuard는 이전 대화까지 포함한 프롬프트 전체를 검사하므로, 기억해 둘 글에 막히는 단어가 있으면 바꿔 둔다.
    // 그대로 두면 그 뒤의 모든 질문이 막힌다(가린 질문의 "[카드번호]"나 AI 답의 "비밀번호" 같은 말)
    static String redact(String text) {
        String result = text;
        for (String word : ChatClientConfig.SENSITIVE_WORDS) {
            result = result.replaceAll("(?i)" + Pattern.quote(word), "민감 정보");
        }
        return result;
    }

    static String forMemory(String answer) {
        String text = redact(answer);
        return text.length() > MEMORY_ANSWER_CHARS ? text.substring(0, MEMORY_ANSWER_CHARS) + "…" : text;
    }

    // 명령 변환에 넘길 이전 대화(메시지마다 앞부분만)
    static String historyText(List<Message> history) {
        if (history.isEmpty()) {
            return "(없음)";
        }
        StringBuilder sb = new StringBuilder();
        for (Message m : history) {
            String text = m.getText() == null ? "" : m.getText();
            sb.append(m.getMessageType() == MessageType.USER ? "사용자: " : "AI: ")
                    .append(text.length() > 150 ? text.substring(0, 150) + "…" : text)
                    .append('\n');
        }
        return sb.toString().strip();
    }

    static String cardSummary(SubscriptionCommand c) {
        StringBuilder sb = new StringBuilder(c.action().name());
        if (c.serviceName() != null) sb.append(" 서비스=").append(c.serviceName());
        if (c.amount() != null) sb.append(" 금액=").append(c.amount().toPlainString()).append(' ')
                .append(c.currency() == null ? "KRW" : c.currency());
        if (c.cycle() != null) sb.append(" 주기=").append(c.cycle());
        if (c.billingDay() != null) sb.append(" 결제일=").append(c.billingDay()).append('일');
        return sb.toString();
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
