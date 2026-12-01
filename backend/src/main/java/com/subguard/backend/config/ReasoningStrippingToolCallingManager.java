package com.subguard.backend.config;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

// 도구를 부른 뒤 대화를 다시 보낼 때 gpt-oss의 추론 내용(reasoningContent)을 뺀다(Spring AI 수업 11/25).
// 그대로 두면 assistant 메시지에 reasoning_content가 실려 Groq가 400(property 'reasoning_content' is unsupported)으로 거절한다
public class ReasoningStrippingToolCallingManager implements ToolCallingManager {

    static final String REASONING = "reasoningContent";

    private final ToolCallingManager delegate;

    public ReasoningStrippingToolCallingManager(ToolCallingManager delegate) {
        this.delegate = delegate;
    }

    @Override
    public List<ToolDefinition> resolveToolDefinitions(ToolCallingChatOptions options) {
        return delegate.resolveToolDefinitions(options);
    }

    @Override
    public ToolExecutionResult executeToolCalls(Prompt prompt, ChatResponse response) {
        ToolExecutionResult result = delegate.executeToolCalls(prompt, response);
        return ToolExecutionResult.builder()
                .conversationHistory(result.conversationHistory().stream().map(ReasoningStrippingToolCallingManager::strip).toList())
                .returnDirect(result.returnDirect())
                .build();
    }

    // 메타데이터가 바꿀 수 없는 Map일 수 있어서, 추론 내용만 뺀 새 메시지를 만든다(내용·도구 호출·첨부는 그대로)
    static Message strip(Message message) {
        if (!(message instanceof AssistantMessage am) || !am.getMetadata().containsKey(REASONING)) {
            return message;
        }
        Map<String, Object> metadata = new HashMap<>(am.getMetadata());
        metadata.remove(REASONING);
        return AssistantMessage.builder()
                .content(am.getText())
                .properties(metadata)
                .toolCalls(am.getToolCalls())
                .media(am.getMedia())
                .build();
    }
}
