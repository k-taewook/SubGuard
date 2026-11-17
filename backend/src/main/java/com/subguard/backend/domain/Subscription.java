package com.subguard.backend.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "subscriptions")
@Getter
@Setter
@NoArgsConstructor
public class Subscription {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "merchant_name", nullable = false)
    private String merchantName;

    // 사용자가 직접 입력한 금액. 숨기기만 한 행은 비어 있다
    @Column(precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(name = "billing_day")
    private Integer billingDay;

    // 직접 등록한 구독의 결제 주기(없으면 등록한 구독이 아님)와 기준 결제일. 기준일부터 주기마다 결제된다
    @Enumerated(EnumType.STRING)
    @Column(name = "billing_cycle")
    private BillingCycle billingCycle;

    @Column(name = "billing_anchor")
    private LocalDate billingAnchor;

    private String category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SubscriptionStatus status = SubscriptionStatus.ACTIVE;

    @Enumerated(EnumType.STRING)
    @Column(name = "detection_source", nullable = false)
    private DetectionSource detectionSource = DetectionSource.MANUAL;

    @Column(name = "confidence")
    private Double confidence;

    // 사용자가 표시한 이용 빈도. 해지 추천('거의 안 씀')에 쓴다
    @Enumerated(EnumType.STRING)
    @Column(name = "usage_level")
    private UsageLevel usageLevel;

    // 구독 목록에서 숨긴 시각. 이후에 새 결제가 들어오면 다시 보여준다
    @Column(name = "hidden_at")
    private Instant hiddenAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public enum SubscriptionStatus {
        ACTIVE, CANCELLED
    }

    public enum DetectionSource {
        EMAIL, CSV, MANUAL, CHATBOT
    }

    public enum BillingCycle {
        WEEKLY, MONTHLY, QUARTERLY, YEARLY
    }

    public enum UsageLevel {
        OFTEN, SOMETIMES, RARELY
    }
}
