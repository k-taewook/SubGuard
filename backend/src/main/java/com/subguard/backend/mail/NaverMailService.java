package com.subguard.backend.mail;

import jakarta.mail.Address;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.FetchProfile;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.InternetAddress;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

@Service
public class NaverMailService {

    private static final String HOST = "imap.naver.com";
    private static final int PORT = 993;
    private static final int SCAN_LIMIT = 200;

    public List<EmailReceiptService.CollectedMail> fetchReceipts(String username, String appPassword) {
        Properties props = new Properties();
        props.put("mail.imaps.connectiontimeout", "10000");
        props.put("mail.imaps.timeout", "20000");
        Session session = Session.getInstance(props);

        try (Store store = session.getStore("imaps")) {
            store.connect(HOST, PORT, username, appPassword);
            Folder inbox = store.getFolder("INBOX");
            inbox.open(Folder.READ_ONLY);
            try {
                return scanInbox(inbox);
            } finally {
                inbox.close(false);
            }
        } catch (AuthenticationFailedException e) {
            // 401은 프론트에서 세션 만료로 처리하므로 네이버 인증 실패는 400으로 구분한다
            throw new MailSyncException(HttpStatus.BAD_REQUEST,
                    "네이버 로그인에 실패했습니다. 메일 환경설정의 IMAP 사용 여부와 애플리케이션 비밀번호를 확인하세요.", e);
        } catch (MessagingException e) {
            throw new MailSyncException(HttpStatus.BAD_GATEWAY, "네이버 IMAP 서버에 연결하지 못했습니다.", e);
        }
    }

    private List<EmailReceiptService.CollectedMail> scanInbox(Folder inbox) throws MessagingException {
        List<EmailReceiptService.CollectedMail> mails = new ArrayList<>();
        int total = inbox.getMessageCount();
        if (total == 0) {
            return mails;
        }
        Message[] messages = inbox.getMessages(Math.max(1, total - SCAN_LIMIT + 1), total);
        FetchProfile profile = new FetchProfile();
        profile.add(FetchProfile.Item.ENVELOPE);
        profile.add(UIDFolder.FetchProfileItem.UID);
        inbox.fetch(messages, profile);

        UIDFolder uidFolder = (UIDFolder) inbox;
        long uidValidity = uidFolder.getUIDValidity();
        for (Message message : messages) {
            String subject = message.getSubject();
            if (!ReceiptKeywords.matches(subject)) {
                continue;
            }
            String externalId = uidValidity + ":" + uidFolder.getUID(message);
            mails.add(new EmailReceiptService.CollectedMail(
                    externalId,
                    formatSender(message.getFrom()),
                    subject,
                    null,
                    message.getReceivedDate() != null ? message.getReceivedDate().toInstant()
                            : message.getSentDate() != null ? message.getSentDate().toInstant() : null));
        }
        return mails;
    }

    private static String formatSender(Address[] from) {
        if (from == null || from.length == 0) {
            return null;
        }
        if (from[0] instanceof InternetAddress address) {
            return address.toUnicodeString();
        }
        return from[0].toString();
    }
}
