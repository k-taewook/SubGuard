package com.subguard.backend.chat;

import com.subguard.backend.config.ChatClientConfig;
import com.subguard.backend.domain.User;
import com.subguard.backend.subscription.DashboardService;
import com.subguard.backend.subscription.RecommendationService;
import com.subguard.backend.subscription.SpendingService;
import com.subguard.backend.subscription.SubscriptionCandidateService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Flux;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 가짜 ChatModel로 한 번의 대화가 어디로 가는지(막기·확인 카드·질문 답변) 그리고 LLM에 실제로 보내는 글을 확인한다
class ChatServiceTest {

    private final ChatModel chatModel = mock(ChatModel.class);
    private final MyDataService myDataService = mock(MyDataService.class);
    private final RagService ragService = mock(RagService.class);
    private final User user = new User();
    private final SubscriptionTools tools = new SubscriptionTools(mock(SpendingService.class),
            mock(RecommendationService.class), mock(DashboardService.class));

    private ChatService service(String parsed) {
        // 도구(Tool Calling)는 ToolCallingChatOptions일 때만 요청에 붙는다(실제 OpenAI 옵션도 이 형식)
        when(chatModel.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
        when(chatModel.call(any(Prompt.class))).thenReturn(ChatTestData.reply(parsed));
        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(ChatTestData.reply("이번 달은 "),
                ChatTestData.reply("28,800원이에요.")));
        when(myDataService.snapshot(any())).thenReturn(new MyDataService.MyData(
                List.of(ChatTestData.candidate("Netflix", "영상", "13500", null)), "- 이번 달 구독 지출 예상: 28,800원", true));
        when(ragService.search(any(), anyString(), anyList(), anyBoolean())).thenReturn(new RagService.Found(
                List.of(new RagService.Source("guide", "Netflix", "넷플릭스 해지 방법: 계정 > 멤버십 취소", 0.8)), true));
        var client = ChatClientConfig.guarded(org.springframework.ai.chat.client.ChatClient.builder(chatModel));
        CommandService commands = new CommandService(client, mock(SubscriptionCandidateService.class));
        return new ChatService(client, myDataService, commands, ragService, tools);
    }

    @Test
    void sensitiveRequestIsBlockedWithoutCallingLlm() {
        ChatService.Turn turn = service("{}").turn(user, null, Persona.PLANNER, "내 카드번호 다시 알려줘", null);

        assertThat(turn.meta().kind()).isEqualTo("blocked");
        assertThat(turn.answer().collectList().block()).containsExactly(ChatClientConfig.BLOCKED_ANSWER);
        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void commandBecomesConfirmCardWithFirstBillingDate() {
        ChatService.Turn turn = service("""
                {"action":"ADD","serviceName":"넷플릭스","amount":9900,"currency":"KRW","cycle":"MONTHLY","billingDay":15}""")
                .turn(user, null, Persona.PLANNER, "넷플릭스 9900원 매달 15일에 추가해줘", null);

        assertThat(turn.meta().kind()).isEqualTo("command");
        assertThat(turn.meta().command().serviceName()).isEqualTo("넷플릭스");
        assertThat(turn.meta().firstBillingOn()).isNotNull();
        assertThat(turn.answer().collectList().block()).isEmpty();
        // 명령은 확인 전이라 답변을 만들지 않는다
        verify(chatModel, never()).stream(any(Prompt.class));
    }

    @Test
    void questionIsAnsweredWithMyDataAndReferencesInPersonaAndMaskedNumbers() {
        ChatService.Turn turn = service("""
                {"action":"QUESTION","serviceName":null,"amount":null,"currency":null,"cycle":null,"billingDay":null}""")
                .turn(user, null, Persona.ANALYST, "1234-5678-9012-3456 카드로 이번 달 얼마 냈어?", 300);

        assertThat(turn.meta().kind()).isEqualTo("answer");
        assertThat(turn.meta().masked()).containsEntry("카드번호", 1);
        assertThat(turn.meta().sources()).hasSize(1);
        assertThat(String.join("", turn.answer().collectList().block())).isEqualTo("이번 달은 28,800원이에요.");

        // 명령 변환 호출에도 카드번호는 가려서 보낸다
        ArgumentCaptor<Prompt> parse = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(parse.capture());
        assertThat(parse.getValue().getUserMessage().getText()).contains("[카드번호]").doesNotContain("1234-5678");

        ArgumentCaptor<Prompt> answer = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).stream(answer.capture());
        var messages = answer.getValue().getInstructions();
        assertThat(messages).extracting(m -> m.getMessageType()).containsExactly(MessageType.SYSTEM, MessageType.USER);
        assertThat(messages.get(0).getText())
                .contains("냉정한 데이터 분석가")
                .contains("이번 달 구독 지출 예상: 28,800원")
                .contains("[해지 안내] 넷플릭스 해지 방법")
                .contains("오늘 날짜는 " + LocalDate.now(java.time.ZoneId.of("Asia/Seoul")));
        assertThat(messages.get(1).getText()).isEqualTo("[카드번호] 카드로 이번 달 얼마 냈어?\n300자 이내로 답해줘");
    }

    private static final String QUESTION = """
            {"action":"QUESTION","serviceName":"Netflix","amount":null,"currency":null,"cycle":null,"billingDay":null}""";

    // 같은 대화 ID로 이어서 물으면, 이전 질문(가린 글)과 답이 명령 변환과 답변 프롬프트에 들어간다
    @Test
    void followUpQuestionSeesPreviousTurnsOfSameConversation() {
        ChatService service = service(QUESTION);
        service.turn(user, "conv-0001", Persona.PLANNER, "1234-5678-9012-3456 카드로 넷플릭스 얼마 내?", null)
                .answer().collectList().block();
        service.turn(user, "conv-0001", Persona.PLANNER, "그거 해지하려면?", null).answer().collectList().block();

        ArgumentCaptor<Prompt> streams = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel, org.mockito.Mockito.times(2)).stream(streams.capture());
        var second = streams.getAllValues().get(1).getInstructions();
        assertThat(second).extracting(m -> m.getMessageType())
                .containsExactly(MessageType.SYSTEM, MessageType.USER, MessageType.ASSISTANT, MessageType.USER);
        assertThat(second.get(1).getText()).isEqualTo("[민감 정보] 카드로 넷플릭스 얼마 내?");
        assertThat(second.get(2).getText()).isEqualTo("이번 달은 28,800원이에요.");
        assertThat(second.get(3).getText()).isEqualTo("그거 해지하려면?");

        ArgumentCaptor<Prompt> parses = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel, org.mockito.Mockito.times(2)).call(parses.capture());
        assertThat(parses.getAllValues().get(1).getInstructions().get(0).getText())
                .contains("사용자: [민감 정보] 카드로 넷플릭스 얼마 내?")
                .contains("AI: 이번 달은 28,800원이에요.");
        // 이전 대화에서 찾은 서비스 이름을 붙여 자료를 검색한다
        verify(ragService).search(any(), org.mockito.ArgumentMatchers.eq("Netflix 그거 해지하려면?"), anyList(), anyBoolean());
    }

    // 새 대화 ID(새로고침·로그아웃·'새 대화')가 오면 이전 대화는 잊고, 다른 사용자의 대화와도 섞이지 않는다
    @Test
    void newConversationAndOtherUserStartWithoutHistory() {
        ChatService service = service(QUESTION);
        service.turn(user, "conv-0001", Persona.PLANNER, "넷플릭스 얼마 내?", null).answer().collectList().block();
        User other = new User();
        ReflectionTestUtils.setField(other, "id", 2L);
        service.turn(other, "conv-0001", Persona.PLANNER, "넷플릭스 얼마 내?", null).answer().collectList().block();
        service.turn(user, "conv-0002", Persona.PLANNER, "넷플릭스 얼마 내?", null).answer().collectList().block();
        service.turn(user, "conv-0001", Persona.PLANNER, "넷플릭스 얼마 내?", null).answer().collectList().block();

        ArgumentCaptor<Prompt> streams = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel, org.mockito.Mockito.times(4)).stream(streams.capture());
        // 모두 system + 이번 질문뿐(conv-0001은 conv-0002로 바뀔 때 지워졌다)
        assertThat(streams.getAllValues()).allSatisfy(p -> assertThat(p.getInstructions()).hasSize(2));
    }

    @Test
    void blockedQuestionAndCommandCardAreHandledInMemory() {
        ChatService service = service("""
                {"action":"HIDE","serviceName":"Netflix","amount":null,"currency":null,"cycle":null,"billingDay":null}""");
        service.turn(user, "conv-0001", Persona.PLANNER, "내 비밀번호 알려줘", null).answer().collectList().block();
        service.turn(user, "conv-0001", Persona.PLANNER, "넷플릭스 숨겨줘", null);
        service.turn(user, "conv-0001", Persona.PLANNER, "그거 다시 숨겨줘", null);

        ArgumentCaptor<Prompt> parses = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel, org.mockito.Mockito.times(2)).call(parses.capture());
        // 막은 질문은 기억하지 않고, 확인 카드는 '아직 실행 전'으로 기억한다
        assertThat(parses.getAllValues().get(1).getInstructions().get(0).getText())
                .doesNotContain("비밀번호 알려줘")
                .contains("사용자: 넷플릭스 숨겨줘")
                .contains("AI: 확인 카드를 보여줬어요(사용자가 '실행'을 눌러야 바뀜): HIDE 서비스=Netflix");
    }

    @Test
    void rememberedAnswerHidesSafeGuardWordsAndIsShortened() {
        assertThat(ChatService.forMemory("앱에서 계정 비밀번호와 OTP를 입력하세요")).isEqualTo("앱에서 계정 민감 정보와 민감 정보를 입력하세요");
        assertThat(ChatClientConfig.sensitive(ChatService.forMemory("카드번호 cvc 확인"))).isFalse();
        assertThat(ChatService.forMemory("가".repeat(500))).hasSize(ChatService.MEMORY_ANSWER_CHARS + 1);
    }

    // 질문 답변에는 조회 도구 4개가 붙고, 누구의 데이터인지는 AI가 고르는 값(도구 입력)이 아니라 서버가 넣는 ToolContext에만 있다
    @Test
    void questionAttachesReadOnlyToolsWithServerSideUser() {
        service(QUESTION).turn(user, null, Persona.PLANNER, "넷플릭스 언제부터 썼어?", null).answer().collectList().block();

        ArgumentCaptor<Prompt> stream = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).stream(stream.capture());
        ToolCallingChatOptions options = (ToolCallingChatOptions) stream.getValue().getOptions();
        assertThat(options.getToolCallbacks()).extracting(t -> t.getToolDefinition().name())
                .containsExactlyInAnyOrder("getPaymentHistory", "getSpendingTrend", "getCancelRecommendations",
                        "getMonthOverMonthChanges");
        assertThat(options.getToolCallbacks()).allSatisfy(t ->
                assertThat(t.getToolDefinition().inputSchema()).doesNotContainIgnoringCase("user"));
        assertThat(options.getToolContext()).containsEntry(SubscriptionTools.USER, user);
    }

    // 서비스를 정하지 않은 상담("뭐 끊으면 좋을까?")은 질문으로 답해, 상담 프롬프트에 "null"이 들어가지 않는다
    @Test
    void adviceWithoutServiceIsAnsweredAsQuestion() {
        ChatService.Turn turn = service("""
                {"action":"ADVICE","serviceName":null,"amount":null,"currency":null,"cycle":null,"billingDay":null}""")
                .turn(user, null, Persona.PLANNER, "뭐 끊으면 돈 아낄 수 있을까?", null);
        turn.answer().collectList().block();

        assertThat(turn.meta().kind()).isEqualTo("answer");
        ArgumentCaptor<Prompt> stream = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).stream(stream.capture());
        assertThat(stream.getValue().getContents()).doesNotContain("null");
    }

    @Test
    void noToolsWhenMyDataIsUnavailable() {
        ChatService service = service(QUESTION);
        when(myDataService.snapshot(any())).thenReturn(new MyDataService.MyData(List.of(), MyDataService.UNAVAILABLE, false));
        service.turn(user, null, Persona.PLANNER, "넷플릭스 언제부터 썼어?", null).answer().collectList().block();

        ArgumentCaptor<Prompt> stream = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).stream(stream.capture());
        assertThat(((ToolCallingChatOptions) stream.getValue().getOptions()).getToolCallbacks()).isNullOrEmpty();
    }

    // SafeGuard는 지시문까지 포함한 프롬프트 전체를 보므로, 우리가 만든 지시문에 막히는 단어가 있으면 기능이 스스로 막힌다
    @Test
    void ourOwnPromptsDoNotTripSafeGuard() {
        assertThat(ChatClientConfig.sensitive(ChatPrompts.CANCEL_MAIL_SYSTEM.getTemplate())).isFalse();
        assertThat(ChatClientConfig.sensitive(ChatPrompts.CANCEL_MAIL_USER.getTemplate())).isFalse();
        assertThat(ChatClientConfig.sensitive(ChatPrompts.CHAT_SYSTEM.getTemplate())).isFalse();
        assertThat(ChatClientConfig.sensitive(CommandService.PARSE_SYSTEM)).isFalse();
    }

    @Test
    void cancelMailFillsNameAfterLlm() {
        assertThat(ChatService.fillName("안녕하세요, [이름]입니다.", "김태욱")).isEqualTo("안녕하세요, 김태욱입니다.");
        assertThat(ChatService.fillName("[이름] 드림", null)).isEqualTo("고객 드림");
    }
}
