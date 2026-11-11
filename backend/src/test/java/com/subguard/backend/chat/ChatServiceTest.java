package com.subguard.backend.chat;

import com.subguard.backend.domain.User;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 실제 Groq 대신 가짜 ChatModel로, 템플릿을 채운 system 메시지와 사용자 메시지가 전달되는지 확인한다
class ChatServiceTest {

    private final ChatModel chatModel = mock(ChatModel.class);
    private final MyDataService myDataService = mock(MyDataService.class);
    private final User user = new User();

    private ChatService serviceAnswering(String answer) {
        when(chatModel.getOptions()).thenReturn(ChatOptions.builder().build());
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(answer)))));
        return new ChatService(ChatClient.builder(chatModel), myDataService);
    }

    private List<org.springframework.ai.chat.messages.Message> sentMessages() {
        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(captor.capture());
        return captor.getValue().getInstructions();
    }

    @Test
    void chatSendsPersonaAndMyDataInSystemMessage() {
        when(myDataService.describe(user)).thenReturn("- 넷플릭스: 이용 중, 17,000원");
        ChatService service = serviceAnswering("이번 달은 17,000원이에요.");

        String answer = service.chat(user, Persona.FRIEND, "이번 달 얼마 나갔어?");

        assertThat(answer).isEqualTo("이번 달은 17,000원이에요.");
        var messages = sentMessages();
        assertThat(messages).extracting(m -> m.getMessageType()).containsExactly(MessageType.SYSTEM, MessageType.USER);
        assertThat(messages.get(0).getText())
                .contains("'친근한 친구'")
                .contains(Persona.FRIEND.guide())
                .contains("- 넷플릭스: 이용 중, 17,000원")
                .doesNotContain("{role}", "{myData}");
        assertThat(messages.get(1).getText()).isEqualTo("이번 달 얼마 나갔어?");
    }

    @Test
    void cancelMailFillsTemplateAndKeepsNameOutOfPrompt() {
        user.setName("김태욱");
        when(myDataService.lastPayment(user, "넷플릭스")).thenReturn("2026-10-15 17,000원");
        ChatService service = serviceAnswering("제목: 해지 요청\n\n안녕하세요, [이름]입니다.");

        String draft = service.cancelMail(user, "넷플릭스", "거의 안 봐요", "한국어");

        assertThat(draft).contains("안녕하세요, 김태욱입니다.").doesNotContain("[이름]");
        var messages = sentMessages();
        assertThat(messages.get(1).getText())
                .contains("넷플릭스 구독 해지 요청 메일을 한국어로")
                .contains("거의 안 봐요")
                .contains("2026-10-15 17,000원");
        // 실제 이름은 외부 LLM으로 보내지 않는다
        assertThat(messages).allSatisfy(m -> assertThat(m.getText()).doesNotContain("김태욱"));
    }

    @Test
    void fillNameUsesDefaultWhenNameMissing() {
        assertThat(ChatService.fillName("[이름] 드림", null)).isEqualTo("고객 드림");
    }
}
