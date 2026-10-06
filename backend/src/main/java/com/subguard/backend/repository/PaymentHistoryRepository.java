package com.subguard.backend.repository;

import com.subguard.backend.domain.PaymentHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;

public interface PaymentHistoryRepository extends JpaRepository<PaymentHistory, Long> {
    List<PaymentHistory> findByUserId(Long userId);

    List<PaymentHistory> findByUserIdOrderByPaidAtDescIdDesc(Long userId);

    List<PaymentHistory> findByUserIdAndSourceAndPaidAtBetween(Long userId, PaymentHistory.Source source,
                                                               LocalDate from, LocalDate to);
}
