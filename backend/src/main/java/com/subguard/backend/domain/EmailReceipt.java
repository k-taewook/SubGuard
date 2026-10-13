package com.subguard.backend.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "email_receipts")
@Getter
@Setter
@NoArgsConstructor
public class EmailReceipt {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Provider provider;

    @Column(name = "external_id", nullable = false)
    private String externalId;

    private String sender;

    @Column(length = 500)
    private String subject;

    @Column(length = 500)
    private String snippet;

    @Column(name = "received_at")
    private Instant receivedAt;

    private String merchant;

    @Column(precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(length = 3)
    private String currency;

    @Column(name = "billed_on")
    private LocalDate billedOn;

    @Column(name = "next_billing_on")
    private LocalDate nextBillingOn;

    // PAID(결제 완료) / SCHEDULED(결제 예고) / OTHER
    @Column(name = "mail_type", length = 20)
    private String mailType;

    @Column(name = "extracted_at")
    private Instant extractedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public enum Provider {
        GMAIL, NAVER
    }
}
