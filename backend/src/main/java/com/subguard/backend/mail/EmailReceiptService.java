package com.subguard.backend.mail;

import com.subguard.backend.domain.EmailReceipt;
import com.subguard.backend.domain.User;
import com.subguard.backend.repository.EmailReceiptRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
public class EmailReceiptService {

    private final EmailReceiptRepository repository;

    public EmailReceiptService(EmailReceiptRepository repository) {
        this.repository = repository;
    }

    public record CollectedMail(String externalId, String sender, String subject, String snippet, Instant receivedAt) {
    }

    @Transactional
    public int saveNew(User user, EmailReceipt.Provider provider, List<CollectedMail> mails) {
        int saved = 0;
        for (CollectedMail mail : mails) {
            if (repository.existsByUserIdAndProviderAndExternalId(user.getId(), provider, mail.externalId())) {
                continue;
            }
            EmailReceipt receipt = new EmailReceipt();
            receipt.setUser(user);
            receipt.setProvider(provider);
            receipt.setExternalId(mail.externalId());
            receipt.setSender(truncate(mail.sender(), 255));
            receipt.setSubject(truncate(mail.subject(), 500));
            receipt.setSnippet(truncate(mail.snippet(), 500));
            receipt.setReceivedAt(mail.receivedAt());
            repository.save(receipt);
            saved++;
        }
        return saved;
    }

    @Transactional(readOnly = true)
    public List<EmailReceipt> list(User user) {
        return repository.findByUserIdOrderByReceivedAtDesc(user.getId());
    }

    private static String truncate(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max);
    }
}
