package com.subguard.backend.controller;

import com.subguard.backend.ai.AiServiceUnavailableException;
import com.subguard.backend.domain.Subscription;
import com.subguard.backend.domain.User;
import com.subguard.backend.service.UserService;
import com.subguard.backend.subscription.RecommendationService;
import com.subguard.backend.subscription.SubscriptionCandidateService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/subscriptions")
public class SubscriptionController {

    private final UserService userService;
    private final SubscriptionCandidateService candidateService;
    private final RecommendationService recommendationService;

    public SubscriptionController(UserService userService, SubscriptionCandidateService candidateService,
                                  RecommendationService recommendationService) {
        this.userService = userService;
        this.candidateService = candidateService;
        this.recommendationService = recommendationService;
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

    // 캘린더 수동 등록: anchor(기준 결제일)부터 cycle마다 amount원. previousName은 이름을 바꿔 고칠 때 예전 이름
    public record RegistrationRequest(@Size(max = 255) String previousName,
                                      @NotBlank @Size(max = 255) String name,
                                      @NotNull @DecimalMin("0") @DecimalMax("9999999999.99") BigDecimal amount,
                                      @NotNull Subscription.BillingCycle cycle,
                                      @NotNull LocalDate anchor,
                                      @Size(max = 50) String category) {
    }

    // 직접 등록하거나 고친다. 정규화해 저장한 이름을 돌려준다(넷플릭스 → Netflix)
    @PutMapping("/registration")
    public Map<String, String> register(Authentication authentication, @Valid @RequestBody RegistrationRequest request) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        String saved = candidateService.register(user, request.previousName(), request.name().strip(), request.amount(),
                request.cycle(), request.anchor(), request.category());
        return Map.of("name", saved);
    }

    // 직접 등록을 지운다. 메일·거래 데이터로 감지된 구독은 그대로 남는다
    @DeleteMapping("/registration")
    public ResponseEntity<Void> unregister(Authentication authentication, @RequestParam @NotBlank String name) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        candidateService.unregister(user, name);
        return ResponseEntity.noContent().build();
    }

    // usage가 null이면 표시를 지운다
    public record UsageRequest(@NotBlank @Size(max = 255) String name, Subscription.UsageLevel usage) {
    }

    // 이용 빈도 표시(자주 씀·가끔·거의 안 씀). '거의 안 씀'은 해지 추천에 올라간다
    @PutMapping("/usage")
    public ResponseEntity<Void> setUsage(Authentication authentication, @Valid @RequestBody UsageRequest request) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        candidateService.setUsage(user, request.name(), request.usage());
        return ResponseEntity.noContent().build();
    }

    // 해지 추천: 거의 안 쓰는 구독, 다른 구독에 포함된 구독, 같은 종류 구독 여러 개
    @GetMapping("/recommendations")
    public List<RecommendationService.Recommendation> recommendations(Authentication authentication) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        return recommendationService.recommendations(user);
    }

    @ExceptionHandler(AiServiceUnavailableException.class)
    public ResponseEntity<Map<String, String>> handleUnavailable(AiServiceUnavailableException e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("message", "가맹점명 정규화·결제 주기 판별에 AI 서비스가 필요합니다. ai-service(8000번)가 실행 중인지 확인하세요."));
    }
}
