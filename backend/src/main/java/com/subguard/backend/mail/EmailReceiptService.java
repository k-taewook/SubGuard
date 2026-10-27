package com.subguard.backend.mail;

import com.subguard.backend.ai.AiServiceClient;
import com.subguard.backend.ai.AiServiceUnavailableException;
import com.subguard.backend.domain.EmailReceipt;
import com.subguard.backend.domain.User;
import com.subguard.backend.repository.EmailReceiptRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Service
public class EmailReceiptService {

    private static final Logger log = LoggerFactory.getLogger(EmailReceiptService.class);
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999.99");

    private final EmailReceiptRepository repository;
    private final AiServiceClient aiServiceClient;

    public EmailReceiptService(EmailReceiptRepository repository, AiServiceClient aiServiceClient) {
        this.repository = repository;
        this.aiServiceClient = aiServiceClient;
    }

    // body는 추출에만 쓰고 DB에는 저장하지 않는다
    public record CollectedMail(String externalId, String sender, String subject, String snippet, Instant receivedAt,
                                String body) {
    }

    // ignored: 구독과 관련 없다고 분류돼(기타) 저장하지 않은 새 메일 수
    public record SaveResult(int saved, int extracted, int ignored, boolean aiAvailable) {
    }

    // 처음 보는 메일은 저장하면서 추출하고, 이미 저장된 메일은 추출 결과가 비어 있을 때만 그 칸을 채운다.
    // AI 서비스 호출이 길어질 수 있어 메일마다 따로 저장한다(전체를 하나의 트랜잭션으로 묶지 않음)
    public SaveResult saveNew(User user, EmailReceipt.Provider provider, List<CollectedMail> mails) {
        int saved = 0;
        int extracted = 0;
        int ignored = 0;
        boolean aiAvailable = true;
        for (CollectedMail mail : mails) {
            Optional<EmailReceipt> existing =
                    repository.findByUserIdAndProviderAndExternalId(user.getId(), provider, mail.externalId());
            // 메일 종류 분류가 생기기 전에 추출된 메일(mail_type 없음)은 다시 추출해 덮어쓴다
            if (existing.isPresent() && existing.get().getExtractedAt() != null && existing.get().getMailType() != null) {
                continue;
            }
            EmailReceipt receipt = existing.orElseGet(() -> newReceipt(user, provider, mail));
            boolean changed = existing.isEmpty();
            if (aiAvailable) {
                try {
                    AiServiceClient.ExtractResult result = aiServiceClient.extract(new AiServiceClient.ExtractRequest(
                            mail.sender(), mail.subject(), mail.body(), mail.receivedAt()));
                    // 넓게 가져온 메일 중 구독과 관련 없는 새 메일(기타)은 저장하지 않는다. 이미 저장된 메일은 그대로 둔다
                    if (existing.isEmpty() && "OTHER".equals(result.mailType())) {
                        ignored++;
                        continue;
                    }
                    applyExtraction(receipt, result);
                    extracted++;
                    changed = true;
                } catch (AiServiceUnavailableException e) {
                    // AI 서비스가 꺼져 있어도 메일 수집은 계속하고, 다음 가져오기 때 다시 추출한다
                    log.warn("AI 서비스 연결 실패로 정보 추출을 건너뜁니다: {}", e.getCause().getMessage());
                    aiAvailable = false;
                }
            }
            if (changed) {
                repository.save(receipt);
            }
            if (existing.isEmpty()) {
                saved++;
            }
        }
        return new SaveResult(saved, extracted, ignored, aiAvailable);
    }

    private static EmailReceipt newReceipt(User user, EmailReceipt.Provider provider, CollectedMail mail) {
        EmailReceipt receipt = new EmailReceipt();
        receipt.setUser(user);
        receipt.setProvider(provider);
        receipt.setExternalId(mail.externalId());
        receipt.setSender(truncate(mail.sender(), 255));
        receipt.setSubject(truncate(mail.subject(), 500));
        receipt.setSnippet(truncate(mail.snippet(), 500));
        receipt.setReceivedAt(mail.receivedAt());
        return receipt;
    }

    private static void applyExtraction(EmailReceipt receipt, AiServiceClient.ExtractResult result) {
        receipt.setMerchant(truncate(result.merchant(), 255));
        BigDecimal amount = result.amount();
        receipt.setAmount(amount != null && amount.abs().compareTo(MAX_AMOUNT) <= 0 ? amount : null);
        receipt.setCurrency(result.currency());
        receipt.setBilledOn(result.billedOn());
        receipt.setNextBillingOn(result.nextBillingOn());
        receipt.setMailType(result.mailType());
        receipt.setExtractedAt(Instant.now());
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
