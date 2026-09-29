package com.subguard.backend.mail;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MailParsingTest {

    @Test
    void matchesKoreanAndEnglishReceiptSubjects() {
        assertTrue(ReceiptKeywords.matches("[넷플릭스] 결제가 완료되었습니다"));
        assertTrue(ReceiptKeywords.matches("Your Spotify Premium Receipt"));
        assertTrue(ReceiptKeywords.matches("ChatGPT Plus SUBSCRIPTION renewed"));
        assertFalse(ReceiptKeywords.matches("주간 뉴스레터"));
        assertFalse(ReceiptKeywords.matches(null));
    }

    @Test
    void gmailQueryRestrictsToSubjectAndRecentYear() {
        String query = ReceiptKeywords.gmailQuery();
        assertTrue(query.startsWith("subject:("));
        assertTrue(query.contains("영수증 OR 결제"));
        assertTrue(query.endsWith("newer_than:1y"));
    }

    @Test
    void convertsGmailMetadataToCollectedMail() {
        GmailService.GmailMessage message = new GmailService.GmailMessage(
                "abc123",
                "Netflix 멤버십 9,900원이 결제되었습니다 &amp; 감사합니다",
                "1758240000000",
                new GmailService.Payload(List.of(
                        new GmailService.Header("From", "Netflix <info@account.netflix.com>"),
                        new GmailService.Header("Subject", "[Netflix] 결제 영수증"))));

        EmailReceiptService.CollectedMail mail = GmailService.toCollected(message);

        assertEquals("abc123", mail.externalId());
        assertEquals("Netflix <info@account.netflix.com>", mail.sender());
        assertEquals("[Netflix] 결제 영수증", mail.subject());
        assertEquals("Netflix 멤버십 9,900원이 결제되었습니다 & 감사합니다", mail.snippet());
        assertEquals(Instant.ofEpochMilli(1758240000000L), mail.receivedAt());
    }

    @Test
    void toleratesMissingHeadersAndDate() {
        GmailService.GmailMessage message = new GmailService.GmailMessage("id", null, null, null);

        EmailReceiptService.CollectedMail mail = GmailService.toCollected(message);

        assertNull(mail.sender());
        assertNull(mail.subject());
        assertNull(mail.snippet());
        assertNull(mail.receivedAt());
    }
}
