package com.subguard.backend.repository;

import com.subguard.backend.domain.EmailReceipt;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface EmailReceiptRepository extends JpaRepository<EmailReceipt, Long> {
    List<EmailReceipt> findByUserIdOrderByReceivedAtDesc(Long userId);

    Optional<EmailReceipt> findByUserIdAndProviderAndExternalId(Long userId, EmailReceipt.Provider provider,
                                                              String externalId);

    Optional<EmailReceipt> findFirstByUserIdAndProviderAndReceivedAtAndSubject(Long userId,
                                                                             EmailReceipt.Provider provider,
                                                                             Instant receivedAt, String subject);
}
