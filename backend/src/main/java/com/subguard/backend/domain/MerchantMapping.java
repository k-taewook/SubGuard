package com.subguard.backend.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

// 사용자가 직접 지정한 '이 결제는 어떤 서비스'(미확인 결제 확인). rawName은 구독 목록에 보이던 이름(정규화된 이름),
// normalizedName은 지정한 서비스명. amount가 있으면 그 금액의 결제에만 적용한다(App Store로 여러 앱을 결제하는 경우)
@Entity
@Table(name = "merchant_mapping")
@Getter
@Setter
@NoArgsConstructor
public class MerchantMapping {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @Column(name = "raw_name", nullable = false)
    private String rawName;

    @Column(name = "normalized_name", nullable = false)
    private String normalizedName;

    @Column(precision = 12, scale = 2)
    private BigDecimal amount;

    private String category;
}
