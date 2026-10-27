package com.subguard.backend.repository;

import com.subguard.backend.domain.Subscription;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SubscriptionRepository extends JpaRepository<Subscription, Long> {
    List<Subscription> findByUserId(Long userId);

    Optional<Subscription> findByUserIdAndMerchantName(Long userId, String merchantName);
}
