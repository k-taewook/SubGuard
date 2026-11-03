package com.subguard.backend.controller;

import com.subguard.backend.ai.AiServiceUnavailableException;
import com.subguard.backend.domain.User;
import com.subguard.backend.service.UserService;
import com.subguard.backend.subscription.SubscriptionCandidateService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.Map;

@RestController
@RequestMapping("/api/subscriptions")
public class SubscriptionController {

    private final UserService userService;
    private final SubscriptionCandidateService candidateService;

    public SubscriptionController(UserService userService, SubscriptionCandidateService candidateService) {
        this.userService = userService;
        this.candidateService = candidateService;
    }

    @GetMapping("/candidates")
    public SubscriptionCandidateService.Result candidates(Authentication authentication) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        return candidateService.candidates(user);
    }

    // amount가 null이면 직접 입력한 금액을 지우고 메일·CSV에서 찾은 금액으로 돌아간다
    public record AmountRequest(@NotBlank @Size(max = 255) String name,
                                @DecimalMin("0") @DecimalMax("9999999999.99") BigDecimal amount) {
    }

    @PutMapping("/amount")
    public ResponseEntity<Void> setAmount(Authentication authentication, @Valid @RequestBody AmountRequest request) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        candidateService.setAmount(user, request.name(), request.amount());
        return ResponseEntity.noContent().build();
    }

    public record HiddenRequest(@NotBlank @Size(max = 255) String name, boolean hidden) {
    }

    // 구독 목록에서 숨기기(삭제 버튼) / 다시 보이기(복원). 메일·거래 데이터는 지우지 않는다
    @PutMapping("/hidden")
    public ResponseEntity<Void> setHidden(Authentication authentication, @Valid @RequestBody HiddenRequest request) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        candidateService.setHidden(user, request.name(), request.hidden());
        return ResponseEntity.noContent().build();
    }

    // source: 구독 목록에 보이던 이름(App Store·동네헬스장 등), amount: 그 금액의 결제만 지정(App Store), target: 지정한 서비스
    public record MappingRequest(@NotBlank @Size(max = 255) String source,
                                 @DecimalMin("0") @DecimalMax("9999999999.99") BigDecimal amount,
                                 @Size(max = 255) String target) {
    }

    // 미확인 결제 확인: 어떤 서비스의 결제인지 지정한다. target이 비어 있으면 지정을 취소한다
    @PutMapping("/mapping")
    public ResponseEntity<Void> setMapping(Authentication authentication, @Valid @RequestBody MappingRequest request) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        if (request.target() == null || request.target().isBlank()) {
            candidateService.unassign(user, request.source(), request.amount());
        } else {
            candidateService.assign(user, request.source(), request.amount(), request.target().strip());
        }
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(AiServiceUnavailableException.class)
    public ResponseEntity<Map<String, String>> handleUnavailable(AiServiceUnavailableException e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("message", "가맹점명 정규화·결제 주기 판별에 AI 서비스가 필요합니다. ai-service(8000번)가 실행 중인지 확인하세요."));
    }
}
