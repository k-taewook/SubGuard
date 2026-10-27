package com.subguard.backend.mail;

import org.junit.jupiter.api.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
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
        assertTrue(query.startsWith("{subject:("));
        assertTrue(query.contains("영수증 OR 결제"));
        assertTrue(query.contains("체험 OR 종료 OR 해지"));
        assertTrue(query.contains("renew OR renewal"));
        assertTrue(query.contains("\"이용 기간\" OR"));
        assertTrue(query.contains("\"auto-renew\""));
        assertTrue(query.contains("from:(googleone-noreply@google.com OR"));
        assertTrue(query.endsWith(")} newer_than:1y"));
    }

    @Test
    void gmailListUriKeepsBracesOfQueryAsEncodedText() {
        java.net.URI uri = GmailService.messagesUri(
                new org.springframework.web.util.DefaultUriBuilderFactory("https://gmail.googleapis.com/gmail/v1").builder());
        assertTrue(uri.getRawQuery().startsWith("q=%7Bsubject"));
        assertTrue(uri.getQuery().startsWith("q=" + ReceiptKeywords.gmailQuery()));
        assertTrue(uri.getQuery().endsWith("&maxResults=200"));
    }

    @Test
    void sendersAreMatchedByExactAddressOrDomain() throws Exception {
        assertTrue(ReceiptKeywords.matchesSender(new jakarta.mail.Address[]{
                new jakarta.mail.internet.InternetAddress("Google One <GoogleOne-NoReply@google.com>")}));
        assertFalse(ReceiptKeywords.matchesSender(new jakarta.mail.Address[]{
                new jakarta.mail.internet.InternetAddress("Google <no-reply@accounts.google.com>")}));
        assertFalse(ReceiptKeywords.matchesSender(null));
        assertTrue(ReceiptKeywords.matches("Google AI Pro 체험판이 종료되었습니다"));
        assertTrue(ReceiptKeywords.matches("ChatGPT Plus 플랜이 갱신되지 않았습니다"));
        assertTrue(ReceiptKeywords.matches("Your ChatGPT Plus plan didn't renew"));
    }

    @Test
    void convertsGmailMetadataToCollectedMail() {
        GmailService.GmailMessage message = new GmailService.GmailMessage(
                "abc123",
                "Netflix 멤버십 9,900원이 결제되었습니다 &amp; 감사합니다",
                "1758240000000",
                new GmailService.Payload(List.of(
                        new GmailService.Header("From", "Netflix <info@account.netflix.com>"),
                        new GmailService.Header("Subject", "[Netflix] 결제 영수증")), "text/plain",
                        new GmailService.Body(encode("결제 금액 17,000원", StandardCharsets.UTF_8)), null));

        EmailReceiptService.CollectedMail mail = GmailService.toCollected(message);

        assertEquals("abc123", mail.externalId());
        assertEquals("Netflix <info@account.netflix.com>", mail.sender());
        assertEquals("[Netflix] 결제 영수증", mail.subject());
        assertEquals("Netflix 멤버십 9,900원이 결제되었습니다 & 감사합니다", mail.snippet());
        assertEquals(Instant.ofEpochMilli(1758240000000L), mail.receivedAt());
        assertEquals("결제 금액 17,000원", mail.body());
    }

    @Test
    void prefersPlainTextPartAndHonorsEucKrCharset() {
        Charset eucKr = Charset.forName("EUC-KR");
        GmailService.Payload html = new GmailService.Payload(null, "text/html",
                new GmailService.Body(encode("<p>HTML 본문</p>", StandardCharsets.UTF_8)), null);
        GmailService.Payload plain = new GmailService.Payload(
                List.of(new GmailService.Header("Content-Type", "text/plain; charset=\"euc-kr\"")), "text/plain",
                new GmailService.Body(encode("넷플릭스 9,900원", eucKr)), null);
        GmailService.Payload root = new GmailService.Payload(null, "multipart/alternative", null, List.of(html, plain));

        assertEquals("넷플릭스 9,900원", GmailService.extractBody(root));
        assertEquals("<p>HTML 본문</p>", GmailService.extractBody(
                new GmailService.Payload(null, "multipart/alternative", null, List.of(html))));
        assertNull(GmailService.extractBody(new GmailService.Payload(null, "text/plain",
                new GmailService.Body("!!not-base64!!"), null)));
    }

    private static String encode(String text, Charset charset) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(charset));
    }

    @Test
    void toleratesMissingHeadersAndDate() {
        GmailService.GmailMessage message = new GmailService.GmailMessage("id", null, null, null);

        EmailReceiptService.CollectedMail mail = GmailService.toCollected(message);

        assertNull(mail.sender());
        assertNull(mail.subject());
        assertNull(mail.snippet());
        assertNull(mail.receivedAt());
        assertNull(mail.body());
    }
}
