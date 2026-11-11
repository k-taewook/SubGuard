package com.subguard.backend.controller;

import com.subguard.backend.chat.ChatService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

// AI 챗봇 질문·답변 API(로그인한 사용자만). 답변은 Advisor 체인(민감 요청 차단·숫자 가리기·길이 제한·로그)을 거친다(7주차)
@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    // maxCharLength: 답변 길이(7주차 MaxCharLengthAdvisor에 넘기는 값). 없으면 1000자
    public record ChatRequest(@NotBlank @Size(max = 1000) String message,
                              @Min(50) @Max(2000) Integer maxCharLength) {
    }

    // 답변과 Advisor가 한 일(SafeGuard로 막았는지, 가린 민감 정보 종류와 개수)
    @PostMapping
    public ChatService.ChatReply chat(@Valid @RequestBody ChatRequest request) {
        return chatService.chat(request.message(), request.maxCharLength());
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
