package com.subguard.backend.chat;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

// AI 챗봇 응답 생성(Spring AI 수업 1주차: ChatClient + system 프롬프트)
@Service
public class ChatService {

    static final String SYSTEM_PROMPT = """
            너는 SubGuard의 구독 관리 도우미야.
            SubGuard는 이메일 영수증과 은행·카드 거래내역 CSV로 사용자의 구독을 찾아 주고,
            이상결제(가격 변동, 해지 후 결제, 중복 결제 등)를 알려 주는 서비스야.
            모든 답변은 한국어로 친절하고 짧게 해 줘.
            아직 사용자의 실제 구독·결제 데이터는 볼 수 없어. 금액이나 결제일을 지어내지 말고,
            그런 질문에는 SubGuard의 대시보드·구독 목록·지출 분석 화면에서 확인하라고 안내해 줘.
            """;

    private final ChatClient chatClient;

    public ChatService(ChatClient.Builder chatClientBuilder) {
        this.chatClient = chatClientBuilder.build();
    }

    public String chat(String message) {
        return chatClient.prompt()
                .system(SYSTEM_PROMPT)
                .user(message)
                .call()
                .content();
    }
}
