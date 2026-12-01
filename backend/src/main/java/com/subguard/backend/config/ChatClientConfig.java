package com.subguard.backend.config;

import com.subguard.backend.chat.advisor.MaskingAdvisor;
import com.subguard.backend.chat.advisor.MaxCharLengthAdvisor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.SafeGuardAdvisor;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

import java.util.List;

// 챗봇이 사용자 글을 LLM(외부 Groq)에 보낼 때 쓰는 ChatClient(Spring AI 수업 7주차 Advisor 체인).
// 실행 순서(order가 작을수록 요청을 먼저 본다): SafeGuard(민감한 단어면 여기서 끝) → Masking(카드·계좌·전화·주민번호 가리기)
// → MaxCharLength(길이 지시) → SimpleLogger(LLM 직전 요청·응답을 DEBUG 로그로. 가린 뒤라 원래 번호는 로그에 남지 않는다)
@Configuration
public class ChatClientConfig {

    public static final List<String> SENSITIVE_WORDS =
            List.of("카드번호", "계좌번호", "비밀번호", "주민등록번호", "CVC", "보안카드", "OTP");
    public static final String BLOCKED_ANSWER =
            "카드번호·계좌번호·비밀번호 같은 민감한 정보는 묻거나 다룰 수 없어요. 결제 내역은 SubGuard 화면에서 직접 확인해 주세요.";

    @Bean
    public ChatClient chatClient(ChatClient.Builder builder) {
        return guarded(builder);
    }

    // Spring AI가 기본 ToolCallingManager 대신 이것을 OpenAI(Groq) 채팅 모델에 넣는다(도구 호출 뒤 추론 내용 제거)
    @Bean
    public ToolCallingManager toolCallingManager() {
        return new ReasoningStrippingToolCallingManager(ToolCallingManager.builder().build());
    }

    // 테스트에서도 같은 체인을 쓰도록 분리
    public static ChatClient guarded(ChatClient.Builder builder) {
        return builder
                .defaultAdvisors(
                        new SafeGuardAdvisor(SENSITIVE_WORDS, BLOCKED_ANSWER, Ordered.HIGHEST_PRECEDENCE),
                        new MaskingAdvisor(Ordered.HIGHEST_PRECEDENCE + 1),
                        new MaxCharLengthAdvisor(Ordered.HIGHEST_PRECEDENCE + 2),
                        new SimpleLoggerAdvisor(Ordered.LOWEST_PRECEDENCE - 1))
                .build();
    }

    // SafeGuard와 같은 단어 목록으로, LLM을 부르기 전에 막을지 정한다(명령 변환 호출도 막기 위해)
    public static boolean sensitive(String text) {
        String lower = text.toLowerCase();
        return SENSITIVE_WORDS.stream().anyMatch(w -> lower.contains(w.toLowerCase()));
    }
}
