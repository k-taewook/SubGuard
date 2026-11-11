package com.subguard.backend.controller;

import com.subguard.backend.ai.AiServiceUnavailableException;
import com.subguard.backend.domain.User;
import com.subguard.backend.service.UserService;
import com.subguard.backend.subscription.DashboardService;
import com.subguard.backend.subscription.ExchangeRateService;
import com.subguard.backend.subscription.SpendingService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

// 대시보드 숫자(이번 달 구독 지출·구독 개수·전월 대비 변화·다가오는 결제)와 지출 분석(최근 6개월 월별·카테고리별)
@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {

    private final UserService userService;
    private final DashboardService dashboardService;
    private final ExchangeRateService exchangeRateService;
    private final SpendingService spendingService;

    public DashboardController(UserService userService, DashboardService dashboardService,
                               ExchangeRateService exchangeRateService, SpendingService spendingService) {
        this.userService = userService;
        this.dashboardService = dashboardService;
        this.exchangeRateService = exchangeRateService;
        this.spendingService = spendingService;
    }

    // 구독 목록 화면에서 외화 구독료를 원화로 바꿔 합계에 넣을 때 쓰는 환율(외화 1단위당 원, 받지 못했으면 비어 있음)
    @GetMapping("/exchange-rates")
    public ExchangeRateService.Rates exchangeRates() {
        return exchangeRateService.current();
    }

    @GetMapping("/summary")
    public DashboardService.Summary summary(Authentication authentication) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        return dashboardService.summary(user);
    }

    @GetMapping("/spending")
    public SpendingService.Spending spending(Authentication authentication) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        return spendingService.spending(user);
    }

    @ExceptionHandler(AiServiceUnavailableException.class)
    public ResponseEntity<Map<String, String>> handleUnavailable(AiServiceUnavailableException e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("message", "구독 계산에 AI 서비스가 필요합니다. ai-service(8000번)가 실행 중인지 확인하세요."));
    }
}
