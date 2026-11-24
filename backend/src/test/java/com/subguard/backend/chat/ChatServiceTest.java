package com.subguard.backend.chat;

import com.subguard.backend.config.ChatClientConfig;
import com.subguard.backend.domain.User;
import com.subguard.backend.subscription.SubscriptionCandidateService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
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

    private ChatService service(String parsed) {
        when(chatModel.getOptions()).thenReturn(ChatOptions.builder().build());
        when(chatModel.call(any(Prompt.class))).thenReturn(ChatTestData.reply(parsed));
        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(ChatTestData.reply("이번 달은 "),
                ChatTestData.reply("28,800원이에요.")));
        when(myDataService.snapshot(user)).thenReturn(new MyDataService.MyData(
                List.of(ChatTestData.candidate("Netflix", "영상", "13500", null)), "- 이번 달 구독 지출 예상: 28,800원", true));
        when(ragService.search(any(), anyString(), anyList(), anyBoolean())).thenReturn(new RagService.Found(
                List.of(new RagService.Source("guide", "Netflix", "넷플릭스 해지 방법: 계정 > 멤버십 취소", 0.8)), true));
        var client = ChatClientConfig.guarded(org.springframework.ai.chat.client.ChatClient.builder(chatModel));
        CommandService commands = new CommandService(client, mock(SubscriptionCandidateService.class));
        return new ChatService(client, myDataService, commands, ragService);
    }

    @Test
    void sensitiveRequestIsBlockedWithoutCallingLlm() {
        ChatService.Turn turn = service("{}").turn(user, Persona.PLANNER, "내 카드번호 다시 알려줘", null);

        assertThat(turn.meta().kind()).isEqualTo("blocked");
        assertThat(turn.answer().collectList().block()).containsExactly(ChatClientConfig.BLOCKED_ANSWER);
        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void commandBecomesConfirmCardWithFirstBillingDate() {
        ChatService.Turn turn = service("""
                {"action":"ADD","serviceName":"넷플릭스","amount":9900,"currency":"KRW","cycle":"MONTHLY","billingDay":15}""")
                .turn(user, Persona.PLANNER, "넷플릭스 9900원 매달 15일에 추가해줘", null);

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
                .turn(user, Persona.ANALYST, "1234-5678-9012-3456 카드로 이번 달 얼마 냈어?", 300);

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
