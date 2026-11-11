package com.subguard.backend.controller;

import com.subguard.backend.chat.ChatService;
import com.subguard.backend.chat.Persona;
import com.subguard.backend.domain.User;
import com.subguard.backend.service.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

// AI 챗봇 질문·답변 API(로그인한 사용자만). 말투 선택과 해지 요청 메일 초안(3주차)
@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    private final ChatService chatService;
    private final UserService userService;

    public ChatController(ChatService chatService, UserService userService) {
        this.chatService = chatService;
        this.userService = userService;
    }

    // persona가 없으면 깐깐한 재무설계사
    public record ChatRequest(@NotBlank @Size(max = 1000) String message, Persona persona) {
    }

    public record ChatResponse(String answer) {
    }

    public record PersonaOption(String key, String label) {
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

    @PostMapping
    public ChatResponse chat(Authentication authentication, @Valid @RequestBody ChatRequest request) {
        Persona persona = request.persona() != null ? request.persona() : Persona.PLANNER;
        return new ChatResponse(chatService.chat(current(authentication), persona, request.message()));
    }

    @PostMapping("/cancel-mail")
    public ChatResponse cancelMail(Authentication authentication, @Valid @RequestBody CancelMailRequest request) {
        return new ChatResponse(chatService.cancelMail(current(authentication), request.serviceName(),
                request.reason(), request.language()));
    }

    private User current(Authentication authentication) {
        return userService.current((OAuth2User) authentication.getPrincipal());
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
