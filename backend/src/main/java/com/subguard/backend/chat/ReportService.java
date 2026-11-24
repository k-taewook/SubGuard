package com.subguard.backend.chat;

import com.subguard.backend.domain.User;
import com.subguard.backend.subscription.SpendingService;
import com.subguard.backend.subscription.SpendingService.CategoryTotal;
import com.subguard.backend.subscription.SpendingService.MonthTotal;
import com.subguard.backend.subscription.SpendingService.ServiceTotal;
import com.subguard.backend.subscription.SpendingService.Spending;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Locale;
import java.util.Map;

// 최근 6개월 구독 지출 리포트(Spring AI 수업 2주차: ChatClient 대신 저수준 ChatModel + Prompt + ChatOptions로 스트리밍)
@Service
public class ReportService {

    static final String SYSTEM_PROMPT = """
            너는 SubGuard의 구독 지출 분석가야.
            사용자가 준 구독 지출 데이터만 근거로 한국어 리포트를 써 줘. 데이터에 없는 숫자는 만들지 마.
            순서: 1) 이번 달 요약 2) 최근 6개월 흐름 3) 지출이 큰 카테고리와 서비스 4) 아껴 볼 만한 점 한두 가지.
            채팅 화면은 마크다운을 그리지 못하니 **, #, 표, 구분선 없이 줄바꿈과 '-' 목록만 써서 짧게 정리해 줘.
            금액은 원 단위로 써 줘.
            """;

    private static final NumberFormat WON = NumberFormat.getIntegerInstance(Locale.KOREA);

    private final ChatModel chatModel;
    private final SpendingService spendingService;
    // ChatOptions를 직접 만들면 설정 파일의 기본 모델이 아니라 SDK 기본값(gpt-5-mini)이 들어가므로 모델을 꼭 지정한다
    private final String model;

    public ReportService(ChatModel chatModel, SpendingService spendingService,
                         @Value("${spring.ai.openai.chat.options.model}") String model) {
        this.chatModel = chatModel;
        this.spendingService = spendingService;
        this.model = model;
    }

    // 지출 계산은 요청 스레드에서 먼저 끝낸다(ai-service가 꺼져 있으면 여기서 바로 예외)
    public Flux<String> streamReport(User user) {
        Spending spending = spendingService.spending(user);

        SystemMessage systemMessage = SystemMessage.builder()
                .text(SYSTEM_PROMPT)
                .build();
        UserMessage userMessage = UserMessage.builder()
                .text("다음 데이터로 구독 지출 리포트를 써 줘.\n\n" + describe(spending))
                .build();
        // 분석 글이라 temperature를 낮춘다. gpt-oss는 생각하는 데도 토큰을 쓰므로 maxTokens는 넉넉히 준다
        OpenAiChatOptions chatOptions = OpenAiChatOptions.builder()
                .model(model)
                .temperature(0.3)
                .maxTokens(2000)
                .build();
        Prompt prompt = Prompt.builder()
                .messages(systemMessage, userMessage)
                .chatOptions(chatOptions)
                .build();

        return chatModel.stream(prompt)
                .map(chatResponse -> {
                    if (chatResponse.getResult() == null) return "";
                    AssistantMessage assistantMessage = chatResponse.getResult().getOutput();
                    if (assistantMessage == null || assistantMessage.getText() == null) return "";
                    return assistantMessage.getText();
                })
                .filter(chunk -> !chunk.isEmpty());
    }

    // LLM에 넘길 지출 데이터 글(원화 금액만, 이메일 원문·카드번호 같은 정보는 들어가지 않는다)
    static String describe(Spending s) {
        StringBuilder sb = new StringBuilder();
        sb.append("기간: ").append(s.from()).append(" ~ ").append(s.to()).append('\n');
        sb.append("6개월 합계: ").append(won(s.total())).append(", 월 평균: ").append(won(s.monthlyAverage())).append('\n');
        sb.append("\n[월별 합계]\n");
        for (MonthTotal m : s.months()) {
            sb.append("- ").append(m.month()).append(": ").append(won(m.total()));
            if (m.current()) {
                sb.append(" (이번 달, 이 중 아직 결제 전 예정 ").append(won(m.remaining())).append(')');
            }
            sb.append('\n');
        }
        sb.append("\n[카테고리별 6개월 합계]\n");
        if (s.categories().isEmpty()) {
            sb.append("- 구독 결제 없음\n");
        }
        for (CategoryTotal c : s.categories()) {
            sb.append("- ").append(c.category()).append(": ").append(won(c.amount()))
                    .append(" (").append(c.share()).append("%)\n");
            for (ServiceTotal svc : c.services()) {
                sb.append("  - ").append(svc.name()).append(": ").append(won(svc.amount()))
                        .append(", 결제 ").append(svc.payments()).append("회\n");
            }
        }
        if (s.unknownAmountPayments() > 0) {
            sb.append("\n금액을 모르는 결제 ").append(s.unknownAmountPayments()).append("건은 합계에서 빠짐\n");
        }
        if (!s.foreign().isEmpty()) {
            sb.append("환율을 받지 못해 합계에서 뺀 외화: ");
            for (Map.Entry<String, BigDecimal> e : s.foreign().entrySet()) {
                sb.append(e.getKey()).append(' ').append(e.getValue().toPlainString()).append(' ');
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private static String won(BigDecimal amount) {
        return WON.format(amount) + "원";
    }
}
