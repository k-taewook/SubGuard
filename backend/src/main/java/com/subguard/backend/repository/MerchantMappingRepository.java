package com.subguard.backend.repository;

import com.subguard.backend.domain.MerchantMapping;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface MerchantMappingRepository extends JpaRepository<MerchantMapping, Long> {
    Optional<MerchantMapping> findByRawName(String rawName);
}
