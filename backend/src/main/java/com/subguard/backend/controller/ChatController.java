package com.subguard.backend.controller;

import com.subguard.backend.ai.AiServiceUnavailableException;
import com.subguard.backend.chat.ChatService;
import com.subguard.backend.chat.RagService;
import com.subguard.backend.chat.RagService.VectorUnavailableException;
import com.subguard.backend.domain.User;
import com.subguard.backend.service.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

// AI 챗봇 질문·답변 API(로그인한 사용자만). /rag는 벡터 DB에서 찾은 자료로 답한다(5주차)
@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    private final ChatService chatService;
    private final RagService ragService;
    private final UserService userService;

    public ChatController(ChatService chatService, RagService ragService, UserService userService) {
        this.chatService = chatService;
        this.ragService = ragService;
        this.userService = userService;
    }

    public record ChatRequest(@NotBlank @Size(max = 1000) String message) {
    }

    public record ChatResponse(String answer) {
    }

    // 1주차: 자료 없이 LLM만으로 답한다(RAG와 비교용)
    @PostMapping
    public ChatResponse chat(@Valid @RequestBody ChatRequest request) {
        return new ChatResponse(chatService.chat(request.message()));
    }

    // 해지 안내와 내 결제 요약을 벡터 DB에 넣는다(임베딩: Ollama bge-m3)
    @PostMapping("/index")
    public RagService.IndexResult index(Authentication authentication) {
        return ragService.index(current(authentication));
    }

    @PostMapping("/rag")
    public RagService.RagAnswer rag(Authentication authentication, @Valid @RequestBody ChatRequest request) {
        return ragService.ask(current(authentication), request.message());
    }

    private User current(Authentication authentication) {
        return userService.current((OAuth2User) authentication.getPrincipal());
    }

    @ExceptionHandler(VectorUnavailableException.class)
    public ResponseEntity<Map<String, String>> handleVector(VectorUnavailableException e) {
        log.warn("벡터 DB·임베딩 실패: {}", e.getCause() == null ? "?" : e.getCause().getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message",
                "자료를 찾지 못했습니다. pgvector(5432)와 Ollama(bge-m3)가 켜져 있는지, backend/.env의 VECTOR_DB_PASSWORD를 확인하세요."));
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
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("message", "AI 답변을 받지 못했습니다. backend/.env의 GROQ_API_KEY와 인터넷 연결을 확인하세요."));
    }
}
