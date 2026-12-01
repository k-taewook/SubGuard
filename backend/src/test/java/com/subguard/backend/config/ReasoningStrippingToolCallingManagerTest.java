package com.subguard.backend.config;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ReasoningStrippingToolCallingManagerTest {

    // 도구 호출 뒤 다시 보낼 assistant 메시지에서 추론 내용만 빼고, 도구 호출은 그대로 둔다
    @Test
    void stripsOnlyReasoningContent() {
        AssistantMessage.ToolCall call = new AssistantMessage.ToolCall("call-1", "function", "getSpendingTrend", "{}");
        AssistantMessage withReasoning = AssistantMessage.builder().content("")
                .properties(Map.of(ReasoningStrippingToolCallingManager.REASONING, "생각 중...", "id", "x"))
                .toolCalls(List.of(call)).build();

        Message stripped = ReasoningStrippingToolCallingManager.strip(withReasoning);

        assertThat(stripped.getMetadata()).doesNotContainKey(ReasoningStrippingToolCallingManager.REASONING).containsKey("id");
        assertThat(((AssistantMessage) stripped).getToolCalls()).containsExactly(call);
        UserMessage user = new UserMessage("질문");
        assertThat(ReasoningStrippingToolCallingManager.strip(user)).isSameAs(user);
    }
}
