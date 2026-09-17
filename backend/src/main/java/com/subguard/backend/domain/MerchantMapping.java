package com.subguard.backend.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "merchant_mapping")
@Getter
@Setter
@NoArgsConstructor
public class MerchantMapping {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "raw_name", nullable = false, unique = true)
    private String rawName;

    @Column(name = "normalized_name", nullable = false)
    private String normalizedName;

    private String category;
}
