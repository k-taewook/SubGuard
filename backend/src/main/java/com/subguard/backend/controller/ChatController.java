package com.subguard.backend.controller;

import com.subguard.backend.chat.CommandService;
import com.subguard.backend.chat.CommandService.ChatReply;
import com.subguard.backend.chat.CommandService.CommandException;
import com.subguard.backend.chat.SubscriptionCommand;
import com.subguard.backend.domain.User;
import com.subguard.backend.service.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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

// AI 챗봇 API(로그인한 사용자만). 문장을 명령으로 바꿔 확인 카드로 돌려주고, 확인하면 실행한다(4주차)
@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    private final CommandService commandService;
    private final UserService userService;

    public ChatController(CommandService commandService, UserService userService) {
        this.commandService = commandService;
        this.userService = userService;
    }

    public record ChatRequest(@NotBlank @Size(max = 1000) String message) {
    }

    public record ApplyRequest(@NotNull SubscriptionCommand command) {
    }

    public record ApplyResponse(String answer) {
    }

    // 일반 질문이면 answer, "계속 쓸까?"면 background+answer, 등록·변경·숨김 명령이면 command(아직 실행 안 함)
    @PostMapping
    public ChatReply chat(Authentication authentication, @Valid @RequestBody ChatRequest request) {
        return commandService.handle(current(authentication), request.message());
    }

    @PostMapping("/command/apply")
    public ApplyResponse apply(Authentication authentication, @Valid @RequestBody ApplyRequest request) {
        return new ApplyResponse(commandService.apply(current(authentication), request.command()));
    }

    private User current(Authentication authentication) {
        return userService.current((OAuth2User) authentication.getPrincipal());
    }

    @ExceptionHandler(CommandException.class)
    public ResponseEntity<Map<String, String>> handleCommand(CommandException e) {
        return ResponseEntity.unprocessableEntity().body(Map.of("message", e.getMessage()));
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
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("message", "AI 답변을 받지 못했습니다. backend/.env의 GROQ_API_KEY와 인터넷 연결을 확인하세요."));
    }
}
