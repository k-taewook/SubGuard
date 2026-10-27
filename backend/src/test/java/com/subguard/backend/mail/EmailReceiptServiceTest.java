package com.subguard.backend.mail;

import com.subguard.backend.ai.AiServiceClient;
import com.subguard.backend.ai.AiServiceUnavailableException;
import com.subguard.backend.domain.EmailReceipt;
import com.subguard.backend.domain.User;
import com.subguard.backend.repository.EmailReceiptRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class EmailReceiptServiceTest {

    private EmailReceiptRepository repository;
    private AiServiceClient ai;
    private EmailReceiptService service;
    private User user;

    private static final AiServiceClient.ExtractResult NETFLIX = new AiServiceClient.ExtractResult(
            "Netflix", "subject", new BigDecimal("17000"), "KRW", LocalDate.of(2026, 9, 15), "rule",
            LocalDate.of(2026, 10, 15), "PAID", "영수증", "", List.of(), true);

    @BeforeEach
    void setUp() {
        repository = mock(EmailReceiptRepository.class);
        ai = mock(AiServiceClient.class);
        service = new EmailReceiptService(repository, ai);
        user = new User();
        user.setId(1L);
    }

    private static EmailReceiptService.CollectedMail mail(String id) {
        return new EmailReceiptService.CollectedMail(id, "Netflix <info@netflix.com>", "[Netflix] 결제 영수증",
                null, Instant.parse("2026-09-15T01:00:00Z"), "결제 금액 17,000원");
    }

    @Test
    void savesNewMailWithExtractedFields() {
        when(repository.findByUserIdAndProviderAndExternalId(eq(1L), any(), eq("a"))).thenReturn(Optional.empty());
        when(ai.extract(any())).thenReturn(NETFLIX);

        EmailReceiptService.SaveResult result = service.saveNew(user, EmailReceipt.Provider.GMAIL, List.of(mail("a")));

        assertEquals(new EmailReceiptService.SaveResult(1, 1, 0, true), result);
        ArgumentCaptor<EmailReceipt> saved = ArgumentCaptor.forClass(EmailReceipt.class);
        verify(repository).save(saved.capture());
        assertEquals("Netflix", saved.getValue().getMerchant());
        assertEquals(new BigDecimal("17000"), saved.getValue().getAmount());
        assertEquals(LocalDate.of(2026, 10, 15), saved.getValue().getNextBillingOn());
        assertNotNull(saved.getValue().getExtractedAt());
    }

    @Test
    void fillsOnlyExtractionForStoredMailAndSkipsAlreadyExtracted() {
        EmailReceipt notExtracted = new EmailReceipt();
        notExtracted.setExternalId("old");
        EmailReceipt extracted = new EmailReceipt();
        extracted.setExternalId("done");
        extracted.setExtractedAt(Instant.now());
        extracted.setMailType("PAID");
        when(repository.findByUserIdAndProviderAndExternalId(eq(1L), any(), eq("old"))).thenReturn(Optional.of(notExtracted));
        when(repository.findByUserIdAndProviderAndExternalId(eq(1L), any(), eq("done"))).thenReturn(Optional.of(extracted));
        when(ai.extract(any())).thenReturn(NETFLIX);

        EmailReceiptService.SaveResult result =
                service.saveNew(user, EmailReceipt.Provider.NAVER, List.of(mail("old"), mail("done")));

        // 새로 저장한 메일은 없고, 추출 전이던 메일 하나만 추출 결과가 채워진다
        assertEquals(new EmailReceiptService.SaveResult(0, 1, 0, true), result);
        verify(repository).save(notExtracted);
        verify(repository, never()).save(extracted);
        verify(ai, times(1)).extract(any());
        assertEquals("Netflix", notExtracted.getMerchant());
        assertEquals("PAID", notExtracted.getMailType());
    }

    @Test
    void reExtractsMailExtractedBeforeMailTypeExisted() {
        // 결제 예고를 결제로 잘못 저장했던 메일: 추출은 됐지만 메일 종류가 비어 있다
        EmailReceipt old = new EmailReceipt();
        old.setExternalId("notice");
        old.setExtractedAt(Instant.parse("2026-10-13T00:00:00Z"));
        old.setBilledOn(LocalDate.of(2026, 10, 2));
        when(repository.findByUserIdAndProviderAndExternalId(eq(1L), any(), eq("notice"))).thenReturn(Optional.of(old));
        when(ai.extract(any())).thenReturn(new AiServiceClient.ExtractResult(
                "Google One", "body", new BigDecimal("29000"), "KRW", null, null, LocalDate.of(2026, 10, 2),
                "SCHEDULED", "가격 변경", "", List.of(), true));

        EmailReceiptService.SaveResult result = service.saveNew(user, EmailReceipt.Provider.GMAIL, List.of(mail("notice")));

        assertEquals(new EmailReceiptService.SaveResult(0, 1, 0, true), result);
        verify(repository).save(old);
        assertEquals("SCHEDULED", old.getMailType());
        assertNull(old.getBilledOn());
        assertEquals(LocalDate.of(2026, 10, 2), old.getNextBillingOn());
    }

    @Test
    void newMailClassifiedAsOtherIsNotSaved() {
        when(repository.findByUserIdAndProviderAndExternalId(eq(1L), any(), any())).thenReturn(Optional.empty());
        when(ai.extract(any())).thenReturn(new AiServiceClient.ExtractResult(
                null, null, null, null, null, null, null, "OTHER", null, "", List.of(), true));

        EmailReceiptService.SaveResult result = service.saveNew(user, EmailReceipt.Provider.GMAIL, List.of(mail("ad")));

        assertEquals(new EmailReceiptService.SaveResult(0, 0, 1, true), result);
        verify(repository, never()).save(any());
    }

    @Test
    void keepsCollectingWhenAiServiceIsDown() {
        when(repository.findByUserIdAndProviderAndExternalId(eq(1L), any(), any())).thenReturn(Optional.empty());
        when(ai.extract(any())).thenThrow(new AiServiceUnavailableException(new RuntimeException("Connection refused")));

        EmailReceiptService.SaveResult result =
                service.saveNew(user, EmailReceipt.Provider.GMAIL, List.of(mail("a"), mail("b")));

        assertEquals(new EmailReceiptService.SaveResult(2, 0, 0, false), result);
        verify(repository, times(2)).save(any());
        // 한 번 실패하면 남은 메일은 AI 호출 없이 저장만 한다
        verify(ai, times(1)).extract(any());
    }
}
