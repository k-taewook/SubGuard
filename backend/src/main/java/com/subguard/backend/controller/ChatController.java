package com.subguard.backend.controller;

import com.subguard.backend.ai.AiServiceUnavailableException;
import com.subguard.backend.chat.ChatService;
import com.subguard.backend.chat.ReportService;
import com.subguard.backend.domain.User;
import com.subguard.backend.service.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

import java.util.Map;

// AI 챗봇 질문·답변 API(로그인한 사용자만). /stream은 답변 조각을 SSE로 흘려보낸다
@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);
    private static final String LLM_FAILED = "AI 답변을 받지 못했습니다. backend/.env의 GROQ_API_KEY와 인터넷 연결을 확인하세요.";

    private final ChatService chatService;
    private final ReportService reportService;
    private final UserService userService;

    public ChatController(ChatService chatService, ReportService reportService, UserService userService) {
        this.chatService = chatService;
        this.reportService = reportService;
        this.userService = userService;
    }

    public record ChatRequest(@NotBlank @Size(max = 1000) String message) {
    }

    public record ChatResponse(String answer) {
    }

    // SSE 한 건. 조각을 JSON으로 감싸야 공백·줄바꿈이 그대로 전달된다
    public record ChatChunk(String text) {
    }

    // 1주차: 답변이 다 만들어진 뒤 한 번에 받는다
    @PostMapping
    public ChatResponse chat(@Valid @RequestBody ChatRequest request) {
        return new ChatResponse(chatService.chat(request.message()));
    }

    // 2주차: ChatClient.stream()
    @PostMapping("/stream")
    public Flux<ServerSentEvent<ChatChunk>> chatStream(@Valid @RequestBody ChatRequest request) {
        return toEvents(chatService.chatStream(request.message()));
    }

    // 2주차: 저수준 ChatModel.stream()으로 내 지출 리포트
    @PostMapping("/report/stream")
    public Flux<ServerSentEvent<ChatChunk>> reportStream(Authentication authentication) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        return toEvents(reportService.streamReport(user));
    }

    // 스트림 도중 LLM 호출이 실패하면 응답이 이미 시작된 뒤라 상태 코드를 바꿀 수 없으므로 error 이벤트로 알린다
    private static Flux<ServerSentEvent<ChatChunk>> toEvents(Flux<String> chunks) {
        return chunks
                .map(text -> ServerSentEvent.builder(new ChatChunk(text)).build())
                .onErrorResume(e -> {
                    log.warn("챗봇 LLM 스트리밍 실패: {}", e.getClass().getSimpleName());
                    return Flux.just(ServerSentEvent.builder(new ChatChunk(LLM_FAILED)).event("error").build());
                });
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

    // LLM 호출 실패(키 없음·잘못된 키·Groq 장애 등). 401은 프론트가 로그아웃 신호로 쓰므로 503으로 돌려준다
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<Map<String, String>> handleLlmFailure(RuntimeException e) {
        log.warn("챗봇 LLM 호출 실패: {}", e.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message", LLM_FAILED));
    }
}
