package com.subguard.backend.mail;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

class MailHeadersTest {

    private static final String SUBJECT = "[카카오페이] 결제가 완료되었어요.";

    private static MimeMessage parse(String headers) throws Exception {
        String raw = headers + "\r\nContent-Type: text/plain; charset=utf-8\r\n\r\n본문\r\n";
        return new MimeMessage(Session.getInstance(new Properties()),
                new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void kakaoPaySenderWithEncodedNameInsideQuotesIsDecoded() throws Exception {
        // 카카오페이 메일의 실제 발신자 형태: 인코딩된 이름을 다시 따옴표로 감쌌다
        MimeMessage message = parse("From: \"\\\"=?utf-8?B?7Lm07Lm07Jik7Y6Y7J20?=\\\"\" <no-reply@kakaopaycorp.net>\r\n"
                + "Subject: =?utf-8?B?W+y5tOy5tOyYpO2OmOydtF0g6rKw7KCc6rCAIOyZhOujjOuQmOyXiOyWtOyalC4=?=");

        // 메일 라이브러리만으로는 인코딩된 그대로 남는다(화면에 "=?utf-8?B?...?="로 보이던 원인)
        assertTrue(((jakarta.mail.internet.InternetAddress) message.getFrom()[0]).getPersonal().contains("=?utf-8?B?"));
        assertEquals("카카오페이 <no-reply@kakaopaycorp.net>", MailHeaders.sender(message.getFrom()));
        assertEquals(SUBJECT, MailHeaders.subject(message.getSubject()));
    }

    @Test
    void quotedEncodedSubjectIsDecodedSoKeywordsMatch() throws Exception {
        MimeMessage message = parse("From: no-reply@kakaopaycorp.net\r\n"
                + "Subject: \"=?utf-8?B?W+y5tOy5tOyYpO2OmOydtF0g6rKw7KCc6rCAIOyZhOujjOuQmOyXiOyWtOyalC4=?=\"");

        assertFalse(ReceiptKeywords.matches(message.getSubject()));
        assertEquals(SUBJECT, MailHeaders.subject(message.getSubject()));
        assertTrue(ReceiptKeywords.matches(MailHeaders.subject(message.getSubject())));
    }

    @Test
    void characterSplitAcrossTwoEncodedWordsIsJoined() {
        // '카'와 다음 글자 사이가 아니라 한 글자 가운데에서 잘린 두 조각
        String split = "=?utf-8?B?W+y5tOw=?= =?utf-8?B?ubTsmKTtjpjsnbRdIOqysOygnOqwgCDsmYTro4zrkJjsl4jslrTsmpQu?=";
        assertEquals(SUBJECT, MailHeaders.decode(split));
    }

    @Test
    void plainAndQuotedPrintableHeadersAreKept() {
        assertEquals("[Netflix] 결제 영수증", MailHeaders.subject("[Netflix] 결제 영수증"));
        assertEquals("Netflix <info@account.netflix.com>", MailHeaders.sender("Netflix <info@account.netflix.com>"));
        assertEquals("결제 완료", MailHeaders.decode("=?UTF-8?Q?=EA=B2=B0=EC=A0=9C_=EC=99=84=EB=A3=8C?="));
        assertEquals("카카오페이 <no-reply@kakaopaycorp.net>",
                MailHeaders.sender("\"\\\"=?utf-8?B?7Lm07Lm07Jik7Y6Y7J20?=\\\"\" <no-reply@kakaopaycorp.net>"));
        assertNull(MailHeaders.subject(null));
    }

    private static boolean fromKnownSender(String address) throws Exception {
        return ReceiptKeywords.matchesSender(new jakarta.mail.Address[]{new jakarta.mail.internet.InternetAddress(address)});
    }

    @Test
    void subscriptionServiceSendersAreCollectedEvenWithoutSubjectKeyword() throws Exception {
        assertTrue(fromKnownSender("no-reply@kakaopaycorp.net"));
        // "아쉽지만 작별 인사를 드립니다"(디즈니+ 해지)처럼 제목에 키워드가 없는 메일: 하위 도메인 주소도 도메인으로 맞춘다
        assertTrue(fromKnownSender("Disney+ <disneyplus@trx.mail2.disneyplus.com>"));
        assertTrue(fromKnownSender("info@account.netflix.com"));
        assertFalse(fromKnownSender("news@notdisneyplus.com"));
        assertFalse(fromKnownSender("promo@coupang.com"));
        assertTrue(ReceiptKeywords.gmailQuery().contains("disneyplus.com"));
    }
}
