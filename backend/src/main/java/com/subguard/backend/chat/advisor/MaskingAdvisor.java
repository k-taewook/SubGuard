package com.subguard.backend.chat.advisor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// 민감한 숫자 가리기(Spring AI 수업 7주차: 직접 만든 Advisor의 전처리).
// 사용자 메시지에 들어간 카드번호·계좌번호·전화번호·주민등록번호를 외부 LLM(Groq)에 보내기 전에 [카드번호] 같은 표시로 바꾼다
public class MaskingAdvisor implements CallAdvisor, StreamAdvisor {

    private static final Logger log = LoggerFactory.getLogger(MaskingAdvisor.class);

    // 응답 context에 무엇을 몇 개 가렸는지 넣는 키(화면 안내용, 원래 값은 넣지 않는다)
    public static final String MASKED_KEY = "masked";

    record Rule(String label, Pattern pattern, int minDigits) {
    }

    // 위에서부터 차례로 적용한다. 날짜(2026-11-11)·금액(17,000)은 숫자가 10자리보다 적어 가리지 않는다
    static final List<Rule> RULES = List.of(
            new Rule("주민등록번호", Pattern.compile("(?<!\\d)\\d{6}-?[1-4]\\d{6}(?!\\d)"), 13),
            new Rule("카드번호", Pattern.compile("(?<!\\d)(?:\\d{4}[- ]?){3}\\d{4}(?!\\d)|(?<!\\d)\\d{4}[- ]?\\d{6}[- ]?\\d{5}(?!\\d)"), 15),
            new Rule("전화번호", Pattern.compile("(?<!\\d)01[016789]-?\\d{3,4}-?\\d{4}(?!\\d)"), 10),
            new Rule("계좌번호", Pattern.compile("(?<!\\d)\\d{2,6}-\\d{2,6}-\\d{2,8}(?:-\\d{1,3})?(?!\\d)"), 10),
            new Rule("계좌번호", Pattern.compile("(?<!\\d)\\d{10,14}(?!\\d)"), 10));

    public record Masked(String text, Map<String, Integer> counts) {
        public boolean changed() {
            return !counts.isEmpty();
        }
    }

    private final int order;

    public MaskingAdvisor(int order) {
        this.order = order;
    }

    // 챗봇 화면 안내(무엇을 몇 개 가렸는지)에도 같은 규칙을 쓴다
    public static Masked mask(String text) {
        if (text == null) {
            return new Masked(null, Map.of());
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        String result = text;
        for (Rule rule : RULES) {
            Matcher m = rule.pattern().matcher(result);
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                long digits = m.group().chars().filter(Character::isDigit).count();
                String replacement = digits >= rule.minDigits() ? "[" + rule.label() + "]" : m.group();
                if (digits >= rule.minDigits()) {
                    counts.merge(rule.label(), 1, Integer::sum);
                }
                m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
            }
            m.appendTail(sb);
            result = sb.toString();
        }
        return new Masked(result, counts);
    }

    // 전처리: 사용자 메시지를 가린 글로 바꾼 요청을 다음 Advisor로 넘긴다
    private Request before(ChatClientRequest request) {
        Masked masked = mask(request.prompt().getUserMessage().getText());
        if (!masked.changed()) {
            return new Request(request, masked);
        }
        log.info("민감한 숫자를 가렸습니다: {}", masked.counts());
        Prompt prompt = request.prompt().augmentUserMessage(
                userMessage -> UserMessage.builder().text(masked.text()).build());
        return new Request(request.mutate().prompt(prompt).build(), masked);
    }

    private record Request(ChatClientRequest request, Masked masked) {
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        Request r = before(request);
        ChatClientResponse response = chain.nextCall(r.request());
        // 후처리: 무엇을 가렸는지 응답 context에 남겨 화면에 알려 준다
        return response.mutate().context(MASKED_KEY, r.masked().counts()).build();
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        Request r = before(request);
        return chain.nextStream(r.request())
                .map(response -> response.mutate().context(MASKED_KEY, r.masked().counts()).build());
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
