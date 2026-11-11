package com.subguard.backend.chat;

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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 가짜 ChatModel로 Advisor 체인(SafeGuard → Masking → MaxCharLength → Logger)이 LLM에 실제로 보내는 메시지를 확인한다
class ChatServiceTest {

    private final ChatModel chatModel = mock(ChatModel.class);

    private ChatService service() {
        when(chatModel.getOptions()).thenReturn(ChatOptions.builder().build());
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("안녕하세요!")))));
        return new ChatService(ChatClient.builder(chatModel));
    }

    private List<org.springframework.ai.chat.messages.Message> sent() {
        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(captor.capture());
        return captor.getValue().getInstructions();
    }

    @Test
    void sendsSystemPromptAndUserMessageWithLengthLimit() {
        ChatService.ChatReply reply = service().chat("넌 누구야?", 300);

        assertThat(reply.answer()).isEqualTo("안녕하세요!");
        assertThat(reply.blocked()).isFalse();
        assertThat(reply.masked()).isEmpty();
        var messages = sent();
        assertThat(messages).extracting(m -> m.getMessageType()).containsExactly(MessageType.SYSTEM, MessageType.USER);
        assertThat(messages.get(0).getText()).contains("구독 관리 도우미");
        assertThat(messages.get(1).getText()).isEqualTo("넌 누구야?\n300자 이내로 답해줘");
    }

    @Test
    void defaultLengthWhenNotGiven() {
        service().chat("안녕", null);

        assertThat(sent().get(1).getText()).endsWith("1000자 이내로 답해줘");
    }

    @Test
    void masksCardNumberBeforeItReachesTheModel() {
        ChatService.ChatReply reply = service().chat("1234-5678-9012-3456 카드로 결제된 구독이 뭐야?", 300);

        assertThat(sent().get(1).getText()).startsWith("[카드번호] 카드로 결제된 구독이 뭐야?").doesNotContain("1234-5678");
        assertThat(reply.masked()).containsEntry("카드번호", 1);
    }

    @Test
    void safeGuardBlocksSensitiveRequestWithoutCallingModel() {
        ChatService.ChatReply reply = service().chat("내 카드번호 다시 알려줘", 300);

        assertThat(reply.blocked()).isTrue();
        assertThat(reply.answer()).isEqualTo(ChatService.BLOCKED_ANSWER);
        verify(chatModel, never()).call(any(Prompt.class));
    }
}
