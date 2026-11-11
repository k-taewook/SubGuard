package com.subguard.backend.chat;

import com.subguard.backend.chat.advisor.MaskingAdvisor;
import com.subguard.backend.chat.advisor.MaxCharLengthAdvisor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.SafeGuardAdvisor;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

// AI 챗봇 응답 생성(Spring AI 수업 1주차: ChatClient + system 프롬프트, 7주차: Advisor 체인)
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

    // SafeGuardAdvisor: 이 단어가 들어간 요청은 LLM에 보내지 않고 바로 아래 안내로 답한다
    static final List<String> SENSITIVE_WORDS = List.of("카드번호", "계좌번호", "비밀번호", "주민등록번호", "CVC", "보안카드", "OTP");
    static final String BLOCKED_ANSWER = "카드번호·계좌번호·비밀번호 같은 민감한 정보는 묻거나 다룰 수 없어요. 결제 내역은 SubGuard 화면에서 직접 확인해 주세요.";

    // 답변과, Advisor가 한 일(SafeGuard로 막았는지, 무엇을 몇 개 가렸는지)
    public record ChatReply(String answer, boolean blocked, Map<String, Integer> masked) {
    }

    private final ChatClient chatClient;

    // Advisor 실행 순서(order가 작을수록 요청을 먼저 본다):
    // 1) SafeGuard: 민감한 단어가 있으면 여기서 끝 2) Masking: 남은 숫자 가리기 3) MaxCharLength: 길이 지시 붙이기
    // 4) SimpleLogger: LLM 직전 요청·응답을 DEBUG 로그로(가린 뒤라 원래 번호는 로그에 남지 않는다)
    public ChatService(ChatClient.Builder chatClientBuilder) {
        this.chatClient = chatClientBuilder
                .defaultSystem(SYSTEM_PROMPT)
                .defaultAdvisors(
                        new SafeGuardAdvisor(SENSITIVE_WORDS, BLOCKED_ANSWER, Ordered.HIGHEST_PRECEDENCE),
                        new MaskingAdvisor(Ordered.HIGHEST_PRECEDENCE + 1),
                        new MaxCharLengthAdvisor(Ordered.HIGHEST_PRECEDENCE + 2),
                        new SimpleLoggerAdvisor(Ordered.LOWEST_PRECEDENCE - 1))
                .build();
    }

    @SuppressWarnings("unchecked")
    public ChatReply chat(String message, Integer maxCharLength) {
        ChatClientResponse response = chatClient.prompt()
                .user(message)
                .advisors(a -> {
                    if (maxCharLength != null) a.param(MaxCharLengthAdvisor.MAX_CHAR_LENGTH, maxCharLength);
                })
                .call()
                .chatClientResponse();
        ChatResponse chatResponse = response.chatResponse();
        String answer = chatResponse == null || chatResponse.getResult() == null ? ""
                : chatResponse.getResult().getOutput().getText();
        Object masked = response.context().get(MaskingAdvisor.MASKED_KEY);
        return new ChatReply(answer, BLOCKED_ANSWER.equals(answer),
                masked instanceof Map<?, ?> m ? (Map<String, Integer>) m : Map.of());
    }
}
