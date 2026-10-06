package com.subguard.backend.transaction;

import com.subguard.backend.domain.PaymentHistory;
import com.subguard.backend.domain.User;
import com.subguard.backend.repository.PaymentHistoryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// 파싱한 CSV 거래내역 중 이미 저장된 것을 빼고 payment_history에 저장한다
@Service
public class TransactionImportService {

    private final PaymentHistoryRepository repository;

    public TransactionImportService(PaymentHistoryRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public int saveNew(User user, List<CsvTransactionParser.ParsedTransaction> transactions) {
        if (transactions.isEmpty()) {
            return 0;
        }
        LocalDate from = transactions.stream().map(CsvTransactionParser.ParsedTransaction::paidAt)
                .min(Comparator.naturalOrder()).orElseThrow();
        LocalDate to = transactions.stream().map(CsvTransactionParser.ParsedTransaction::paidAt)
                .max(Comparator.naturalOrder()).orElseThrow();
        List<CsvTransactionParser.ParsedTransaction> existing = repository
                .findByUserIdAndSourceAndPaidAtBetween(user.getId(), PaymentHistory.Source.CSV, from, to).stream()
                .map(p -> new CsvTransactionParser.ParsedTransaction(p.getPaidAt(), p.getMerchantRawName(), p.getAmount()))
                .toList();

        List<CsvTransactionParser.ParsedTransaction> fresh = newOnly(transactions, existing);
        for (CsvTransactionParser.ParsedTransaction t : fresh) {
            PaymentHistory payment = new PaymentHistory();
            payment.setUser(user);
            payment.setMerchantRawName(t.merchant());
            payment.setAmount(t.amount());
            payment.setPaidAt(t.paidAt());
            payment.setSource(PaymentHistory.Source.CSV);
            repository.save(payment);
        }
        return fresh.size();
    }

    // 같은 날 같은 곳에서 같은 금액을 두 번 결제하는 경우도 있으므로, 건수를 세어 이미 저장된 건수만큼만 뺀다
    static List<CsvTransactionParser.ParsedTransaction> newOnly(List<CsvTransactionParser.ParsedTransaction> incoming,
                                                               List<CsvTransactionParser.ParsedTransaction> existing) {
        Map<CsvTransactionParser.ParsedTransaction, Integer> remaining = new HashMap<>();
        for (CsvTransactionParser.ParsedTransaction t : existing) {
            remaining.merge(t, 1, Integer::sum);
        }
        List<CsvTransactionParser.ParsedTransaction> fresh = new ArrayList<>();
        for (CsvTransactionParser.ParsedTransaction t : incoming) {
            int count = remaining.getOrDefault(t, 0);
            if (count > 0) {
                remaining.put(t, count - 1);
            } else {
                fresh.add(t);
            }
        }
        return fresh;
    }

    @Transactional(readOnly = true)
    public List<PaymentHistory> list(User user) {
        return repository.findByUserIdOrderByPaidAtDescIdDesc(user.getId());
    }
}
