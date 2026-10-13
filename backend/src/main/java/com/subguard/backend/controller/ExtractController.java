package com.subguard.backend.controller;

import com.subguard.backend.ai.AiServiceClient;
import com.subguard.backend.ai.AiServiceUnavailableException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

// 메일 수집 화면의 "추출 테스트" 카드용. 붙여 넣은 메일을 AI 서비스로 넘겨 추출 결과만 돌려주고 아무것도 저장하지 않는다
@RestController
@RequestMapping("/api/extract")
public class ExtractController {

    private final AiServiceClient aiServiceClient;

    public ExtractController(AiServiceClient aiServiceClient) {
        this.aiServiceClient = aiServiceClient;
    }

    public record PreviewRequest(String sender, String subject, @NotBlank String body) {
    }

    @PostMapping("/preview")
    public AiServiceClient.ExtractResult preview(@Valid @RequestBody PreviewRequest request) {
        return aiServiceClient.extract(
                new AiServiceClient.ExtractRequest(request.sender(), request.subject(), request.body(), null));
    }

    @ExceptionHandler(AiServiceUnavailableException.class)
    public ResponseEntity<Map<String, String>> handleUnavailable(AiServiceUnavailableException e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("message", "AI 서비스에 연결하지 못했습니다. ai-service(8000번)가 실행 중인지 확인하세요."));
    }
}
