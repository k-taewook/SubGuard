package com.subguard.backend.repository;

import com.subguard.backend.domain.EmailReceipt;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EmailReceiptRepository extends JpaRepository<EmailReceipt, Long> {
    List<EmailReceipt> findByUserIdOrderByReceivedAtDesc(Long userId);

    boolean existsByUserIdAndProviderAndExternalId(Long userId, EmailReceipt.Provider provider, String externalId);
}
