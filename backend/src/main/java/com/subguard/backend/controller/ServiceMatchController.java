package com.subguard.backend.controller;

import com.subguard.backend.ai.AiServiceUnavailableException;
import com.subguard.backend.chat.ServiceMatcher;
import com.subguard.backend.chat.ServiceMatcher.MatchResult;
import com.subguard.backend.chat.ServiceMatcher.MatchUnavailableException;
import com.subguard.backend.domain.User;
import com.subguard.backend.service.UserService;
import com.subguard.backend.subscription.SubscriptionCandidateService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

// 서비스명 매칭 API(6주차): 이름 맞히기, 미확인 결제 추천, 내 서비스 추가(중복 체크)
@RestController
@RequestMapping("/api/match")
public class ServiceMatchController {

    private static final Logger log = LoggerFactory.getLogger(ServiceMatchController.class);

    private final ServiceMatcher serviceMatcher;
    private final SubscriptionCandidateService candidateService;
    private final UserService userService;

    public ServiceMatchController(ServiceMatcher serviceMatcher, SubscriptionCandidateService candidateService,
                                  UserService userService) {
        this.serviceMatcher = serviceMatcher;
        this.candidateService = candidateService;
        this.userService = userService;
    }

    public record MatchRequest(@NotBlank @Size(max = 100) String text) {
    }

    public record AddRequest(@NotBlank @Size(max = 100) String name, @Size(max = 30) String category) {
    }

    public record AddResponse(String message) {
    }

    @PostMapping
    public MatchResult match(Authentication authentication, @Valid @RequestBody MatchRequest request) {
        return serviceMatcher.match(current(authentication).getId(), request.text().trim());
    }

    // 구독 목록에서 사전에 없는 이름(known=false, 동네헬스장·App Store 등)마다 가장 가까운 서비스를 추천한다
    @GetMapping("/unknown")
    public List<MatchResult> unknown(Authentication authentication) {
        User user = current(authentication);
        return candidateService.candidates(user).candidates().stream()
                .filter(c -> !c.known())
                .map(c -> serviceMatcher.match(user.getId(), c.name()))
                .toList();
    }

    @PostMapping("/catalog")
    public AddResponse add(Authentication authentication, @Valid @RequestBody AddRequest request) {
        return new AddResponse(serviceMatcher.addMine(current(authentication).getId(), request.name().trim(),
                request.category() == null || request.category().isBlank() ? "기타" : request.category().trim()));
    }

    private User current(Authentication authentication) {
        return userService.current((OAuth2User) authentication.getPrincipal());
    }

    @ExceptionHandler(MatchUnavailableException.class)
    public ResponseEntity<Map<String, String>> handleMatch(MatchUnavailableException e) {
        log.warn("서비스명 매칭 실패: {}", e.getCause() == null ? "?" : e.getCause().getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message",
                "서비스 사전을 쓰지 못했습니다. pgvector(5432)와 Ollama(bge-m3)가 켜져 있는지, backend/.env의 VECTOR_DB_PASSWORD를 확인하세요."));
    }

    @ExceptionHandler(AiServiceUnavailableException.class)
    public ResponseEntity<Map<String, String>> handleUnavailable(AiServiceUnavailableException e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("message", "구독 계산에 AI 서비스가 필요합니다. ai-service(8000번)가 실행 중인지 확인하세요."));
    }
}
