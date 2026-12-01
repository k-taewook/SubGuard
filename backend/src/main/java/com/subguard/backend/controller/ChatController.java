package com.subguard.backend.controller;

import com.subguard.backend.ai.AiServiceUnavailableException;
import com.subguard.backend.chat.ChatService;
import com.subguard.backend.chat.CommandService.CommandException;
import com.subguard.backend.chat.Persona;
import com.subguard.backend.chat.ReportService;
import com.subguard.backend.chat.SubscriptionCommand;
import com.subguard.backend.domain.User;
import com.subguard.backend.service.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

// AI 챗봇 API(로그인한 사용자만). /stream은 먼저 meta 이벤트(확인 카드·참고 자료·가린 정보)를 보내고
// 이어서 답변 조각을 SSE로 흘려보낸다. 명령은 /command/apply로 확인한 뒤에만 실행한다
@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final String LLM_FAILED = "AI 답변을 받지 못했습니다. backend/.env의 GROQ_API_KEY와 인터넷 연결을 확인하세요.";

    private final ChatService chatService;
    private final ReportService reportService;
    private final UserService userService;

    public ChatController(ChatService chatService, ReportService reportService, UserService userService) {
        this.chatService = chatService;
        this.reportService = reportService;
        this.userService = userService;
    }

    // persona가 없으면 깐깐한 재무설계사, maxCharLength(답변 길이)가 없으면 길이 지시를 붙이지 않는다
    // conversationId: 화면이 대화마다 만드는 ID. 같은 ID로 오는 동안 최근 대화를 기억한다(없으면 기억하지 않음)
    public record ChatRequest(@NotBlank @Size(max = 1000) String message, Persona persona,
                              @Min(50) @Max(2000) Integer maxCharLength,
                              @Pattern(regexp = CONVERSATION_ID) String conversationId) {
    }

    private static final String CONVERSATION_ID = "[A-Za-z0-9-]{8,64}";

    public record ChatResponse(String answer) {
    }

    // SSE 한 건. 조각을 JSON으로 감싸야 공백·줄바꿈이 그대로 전달된다
    public record ChatChunk(String text) {
    }

    public record PersonaOption(String key, String label) {
    }

    public record ApplyRequest(@NotNull SubscriptionCommand command, @Pattern(regexp = CONVERSATION_ID) String conversationId) {
    }

    // language: 한국어 또는 영어(해외 서비스 고객센터용)
    public record CancelMailRequest(@NotBlank @Size(max = 100) String serviceName,
                                    @NotBlank @Size(max = 300) String reason,
                                    @NotBlank @Pattern(regexp = "한국어|영어") String language) {
    }

    @GetMapping("/personas")
    public List<PersonaOption> personas() {
        return Arrays.stream(Persona.values()).map(p -> new PersonaOption(p.name(), p.label())).toList();
    }

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<Object>> chat(Authentication authentication, @Valid @RequestBody ChatRequest request) {
        Persona persona = request.persona() != null ? request.persona() : Persona.PLANNER;
        ChatService.Turn turn = chatService.turn(current(authentication), request.conversationId(), persona,
                request.message(), request.maxCharLength());
        return Flux.concat(Flux.just(ServerSentEvent.<Object>builder(turn.meta()).event("meta").build()),
                chunks(turn.answer()));
    }

    // 확인 카드에서 "실행"을 눌렀을 때만 실제로 등록·변경·숨김을 한다
    @PostMapping("/command/apply")
    public ChatResponse apply(Authentication authentication, @Valid @RequestBody ApplyRequest request) {
        return new ChatResponse(chatService.apply(current(authentication), request.conversationId(), request.command(),
                LocalDate.now(KST)));
    }

    // 최근 6개월 지출 리포트(2주차: 저수준 ChatModel.stream())
    @PostMapping(value = "/report/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<Object>> report(Authentication authentication) {
        return chunks(reportService.streamReport(current(authentication)));
    }

    @PostMapping("/cancel-mail")
    public ChatResponse cancelMail(Authentication authentication, @Valid @RequestBody CancelMailRequest request) {
        return new ChatResponse(chatService.cancelMail(current(authentication), request.serviceName().strip(),
                request.reason(), request.language()));
    }

    // 스트림 도중 LLM 호출이 실패하면 응답이 이미 시작된 뒤라 상태 코드를 바꿀 수 없으므로 error 이벤트로 알린다
    private static Flux<ServerSentEvent<Object>> chunks(Flux<String> answer) {
        return answer
                .map(text -> ServerSentEvent.<Object>builder(new ChatChunk(text)).build())
                .onErrorResume(e -> {
                    log.warn("챗봇 LLM 스트리밍 실패: {}", e.getClass().getSimpleName());
                    return Flux.just(ServerSentEvent.<Object>builder(new ChatChunk(LLM_FAILED)).event("error").build());
                });
    }

    private User current(Authentication authentication) {
        return userService.current((OAuth2User) authentication.getPrincipal());
    }

    @ExceptionHandler(CommandException.class)
    public ResponseEntity<Map<String, String>> handleCommand(CommandException e) {
        return ResponseEntity.unprocessableEntity().body(Map.of("message", e.getMessage()));
    }

    @ExceptionHandler(AiServiceUnavailableException.class)
    public ResponseEntity<Map<String, String>> handleUnavailable(AiServiceUnavailableException e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("message", "구독 계산에 AI 서비스가 필요합니다. ai-service(8000번)가 실행 중인지 확인하세요."));
    }

    // 요청 본문이 JSON이 아니거나 글자 인코딩이 깨진 경우(LLM 실패로 오인하지 않도록 따로 처리)
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> handleBadRequest(HttpMessageNotReadableException e) {
        return ResponseEntity.badRequest().body(Map.of("message", "요청 형식이 올바르지 않습니다."));
    }

    // LLM 호출 실패(키 없음·잘못된 키·Groq 장애·JSON으로 못 바꾼 응답 등). 401은 프론트가 로그아웃 신호로 쓰므로 503으로 돌려준다
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<Map<String, String>> handleLlmFailure(RuntimeException e) {
        log.warn("챗봇 LLM 호출 실패: {}", e.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message", LLM_FAILED));
    }
}
