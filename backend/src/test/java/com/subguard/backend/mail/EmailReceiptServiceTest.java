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

        assertEquals(new EmailReceiptService.SaveResult(1, 1, 0, true, List.of()), result);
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
        extracted.setExtractedAt(EmailReceiptService.RULES_UPDATED_AT.plusSeconds(60));
        extracted.setMailType("PAID");
        when(repository.findByUserIdAndProviderAndExternalId(eq(1L), any(), eq("old"))).thenReturn(Optional.of(notExtracted));
        when(repository.findByUserIdAndProviderAndExternalId(eq(1L), any(), eq("done"))).thenReturn(Optional.of(extracted));
        when(ai.extract(any())).thenReturn(NETFLIX);

        EmailReceiptService.SaveResult result =
                service.saveNew(user, EmailReceipt.Provider.NAVER, List.of(mail("old"), mail("done")));

        // 새로 저장한 메일은 없고, 추출 전이던 메일 하나만 추출 결과가 채워진다
        assertEquals(new EmailReceiptService.SaveResult(0, 1, 0, true, List.of()), result);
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

        assertEquals(new EmailReceiptService.SaveResult(0, 1, 0, true, List.of()), result);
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

        assertEquals(1, result.ignored());
        assertEquals(List.of(new EmailReceiptService.IgnoredMail("Netflix <info@netflix.com>", "[Netflix] 결제 영수증",
                Instant.parse("2026-09-15T01:00:00Z"), "결제·구독 관련 문구 없음")), result.ignoredMails());
        verify(repository, never()).save(any());
    }

    @Test
    void keepsCollectingWhenAiServiceIsDown() {
        when(repository.findByUserIdAndProviderAndExternalId(eq(1L), any(), any())).thenReturn(Optional.empty());
        when(ai.extract(any())).thenThrow(new AiServiceUnavailableException(new RuntimeException("Connection refused")));

        EmailReceiptService.SaveResult result =
                service.saveNew(user, EmailReceipt.Provider.GMAIL, List.of(mail("a"), mail("b")));

        assertEquals(new EmailReceiptService.SaveResult(2, 0, 0, false, List.of()), result);
        verify(repository, times(2)).save(any());
        // 한 번 실패하면 남은 메일은 AI 호출 없이 저장만 한다
        verify(ai, times(1)).extract(any());
    }

    @Test
    void reExtractsMailExtractedBeforeRulesChangedAndFixesBrokenSender() {
        // 예전 규칙으로 가맹점이 카드사(농협)로, 발신자는 인코딩된 그대로 저장된 카카오페이 영수증
        EmailReceipt kakao = new EmailReceipt();
        kakao.setExternalId("kakao");
        kakao.setExtractedAt(EmailReceiptService.RULES_UPDATED_AT.minusSeconds(60));
        kakao.setMailType("PAID");
        kakao.setMerchant("농협");
        kakao.setSender("\"\\\"=?utf-8?B?7Lm07Lm07Jik7Y6Y7J20?=\\\"\" <no-reply@kakaopaycorp.net>");
        EmailReceipt fresh = new EmailReceipt();
        fresh.setExternalId("fresh");
        fresh.setExtractedAt(EmailReceiptService.RULES_UPDATED_AT.plusSeconds(60));
        fresh.setMailType("PAID");
        when(repository.findByUserIdAndProviderAndExternalId(eq(1L), any(), eq("kakao"))).thenReturn(Optional.of(kakao));
        when(repository.findByUserIdAndProviderAndExternalId(eq(1L), any(), eq("fresh"))).thenReturn(Optional.of(fresh));
        when(ai.extract(any())).thenReturn(new AiServiceClient.ExtractResult(
                "YouTube Premium", "field", new BigDecimal("14900"), "KRW", LocalDate.of(2026, 9, 23), "rule", null,
                "PAID", "결제가 완료", "", List.of(), true));
        EmailReceiptService.CollectedMail mail = new EmailReceiptService.CollectedMail("kakao",
                "카카오페이 <no-reply@kakaopaycorp.net>", "[카카오페이] 결제가 완료되었어요.", null,
                Instant.parse("2026-09-23T05:28:15Z"), "구매처 Google");

        EmailReceiptService.SaveResult result =
                service.saveNew(user, EmailReceipt.Provider.NAVER, List.of(mail, mail("fresh")));

        // 규칙이 바뀐 뒤 추출한 메일은 건너뛴다
        assertEquals(new EmailReceiptService.SaveResult(0, 1, 0, true, List.of()), result);
        verify(ai, times(1)).extract(any());
        assertEquals("YouTube Premium", kakao.getMerchant());
        assertEquals("카카오페이 <no-reply@kakaopaycorp.net>", kakao.getSender());
        verify(repository).save(kakao);
        verify(repository, never()).save(fresh);
    }

    @Test
    void mailMovedToAnotherFolderIsRecognizedByReceivedTimeAndSubject() {
        // 받은메일함(ID 777:10)에서 저장한 메일을 사용자가 다른 메일함으로 옮겨 ID가 바뀐 경우
        EmailReceipt saved = new EmailReceipt();
        saved.setExternalId("777:10");
        saved.setExtractedAt(EmailReceiptService.RULES_UPDATED_AT.plusSeconds(60));
        saved.setMailType("PAID");
        when(repository.findByUserIdAndProviderAndExternalId(eq(1L), any(), eq("결제/888:5"))).thenReturn(Optional.empty());
        when(repository.findFirstByUserIdAndProviderAndReceivedAtAndSubject(eq(1L), any(),
                eq(Instant.parse("2026-09-15T01:00:00Z")), eq("[Netflix] 결제 영수증"))).thenReturn(Optional.of(saved));

        EmailReceiptService.SaveResult result =
                service.saveNew(user, EmailReceipt.Provider.NAVER, List.of(mail("결제/888:5")));

        assertEquals(new EmailReceiptService.SaveResult(0, 0, 0, true, List.of()), result);
        verify(repository, never()).save(any());
        verify(ai, never()).extract(any());
    }
}
