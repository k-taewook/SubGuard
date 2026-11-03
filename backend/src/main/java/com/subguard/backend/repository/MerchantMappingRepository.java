package com.subguard.backend.repository;

import com.subguard.backend.domain.MerchantMapping;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MerchantMappingRepository extends JpaRepository<MerchantMapping, Long> {
    List<MerchantMapping> findByUserId(Long userId);
}
