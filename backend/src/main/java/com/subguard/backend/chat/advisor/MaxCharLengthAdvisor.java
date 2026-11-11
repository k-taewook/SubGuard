package com.subguard.backend.chat.advisor;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;

// 답변 길이 제한(Spring AI 수업 7주차 실습 Advisor를 그대로 가져옴).
// 호출할 때 .advisors(a -> a.param(MAX_CHAR_LENGTH, 300))으로 넘긴 값을 사용자 메시지 끝에 "N자 이내로 답해줘"로 붙인다
public class MaxCharLengthAdvisor implements CallAdvisor {

    public static final String MAX_CHAR_LENGTH = "maxCharLength";
    static final int DEFAULT_MAX_CHAR_LENGTH = 1000;

    private final int order;

    public MaxCharLengthAdvisor(int order) {
        this.order = order;
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        Integer maxCharLength = (Integer) request.context().get(MAX_CHAR_LENGTH);
        if (maxCharLength == null) {
            maxCharLength = DEFAULT_MAX_CHAR_LENGTH;
        }
        String limitText = "\n" + maxCharLength + "자 이내로 답해줘";
        Prompt updatedPrompt = request.prompt().augmentUserMessage(
                userMessage -> UserMessage.builder()
                        .text(userMessage.getText() + limitText)
                        .build());
        ChatClientRequest updatedRequest = request.mutate().prompt(updatedPrompt).build();
        return chain.nextCall(updatedRequest);
    }

    @Override
    public String getName() {
        return getClass().getSimpleName();
    }

    @Override
    public int getOrder() {
        return order;
    }
}
