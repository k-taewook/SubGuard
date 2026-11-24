package com.subguard.backend.chat.advisor;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

// 답변 길이 제한(Spring AI 수업 7주차 실습 Advisor). 호출할 때 .advisors(a -> a.param(MAX_CHAR_LENGTH, 300))으로
// 넘긴 값을 사용자 메시지 끝에 "N자 이내로 답해줘"로 붙인다. 값을 넘기지 않은 호출(명령 변환 등)은 그대로 둔다
public class MaxCharLengthAdvisor implements CallAdvisor, StreamAdvisor {

    public static final String MAX_CHAR_LENGTH = "maxCharLength";

    private final int order;

    public MaxCharLengthAdvisor(int order) {
        this.order = order;
    }

    private static ChatClientRequest limit(ChatClientRequest request) {
        if (!(request.context().get(MAX_CHAR_LENGTH) instanceof Integer maxCharLength)) {
            return request;
        }
        String limitText = "\n" + maxCharLength + "자 이내로 답해줘";
        Prompt updatedPrompt = request.prompt().augmentUserMessage(
                userMessage -> UserMessage.builder()
                        .text(userMessage.getText() + limitText)
                        .build());
        return request.mutate().prompt(updatedPrompt).build();
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        return chain.nextCall(limit(request));
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        return chain.nextStream(limit(request));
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
