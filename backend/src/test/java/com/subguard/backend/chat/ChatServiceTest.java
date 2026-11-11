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
import reactor.core.publisher.Flux;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 실제 Groq 대신 가짜 ChatModel로 system 프롬프트·사용자 메시지가 함께 전달되는지 확인한다
class ChatServiceTest {

    @Test
    void sendsSystemPromptAndUserMessage() {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.getOptions()).thenReturn(ChatOptions.builder().build());
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("안녕하세요!")))));
        ChatService service = new ChatService(ChatClient.builder(chatModel));

        String answer = service.chat("넌 누구야?");

        assertThat(answer).isEqualTo("안녕하세요!");
        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(captor.capture());
        var messages = captor.getValue().getInstructions();
        assertThat(messages).extracting(m -> m.getMessageType()).containsExactly(MessageType.SYSTEM, MessageType.USER);
        assertThat(messages.get(0).getText()).contains("구독 관리 도우미");
        assertThat(messages.get(1).getText()).isEqualTo("넌 누구야?");
    }

    @Test
    void streamsAnswerChunks() {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.getOptions()).thenReturn(ChatOptions.builder().build());
        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(
                new ChatResponse(List.of(new Generation(new AssistantMessage("안녕")))),
                new ChatResponse(List.of(new Generation(new AssistantMessage("하세요!"))))));
        ChatService service = new ChatService(ChatClient.builder(chatModel));

        List<String> chunks = service.chatStream("인사해 줘").collectList().block();

        assertThat(chunks).containsExactly("안녕", "하세요!");
    }
}
