package com.subguard.backend.mail;

import jakarta.mail.Address;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.FetchProfile;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.InternetAddress;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

// 네이버·Gmail 받은편지함에 IMAP(애플리케이션 비밀번호)으로 접속해 영수증 메일을 찾는다
@Service
public class ImapMailService {

    private static final int PORT = 993;
    private static final int SCAN_LIMIT = 200;

    public enum Server {
        NAVER("imap.naver.com", "네이버", "", "메일 환경설정의 IMAP 사용 여부와 애플리케이션 비밀번호를 확인하세요."),
        // Gmail API로 가져온 메일 ID와 겹치지 않도록 externalId 앞에 imap:을 붙인다
        GMAIL("imap.gmail.com", "Gmail", "imap:", "Google 계정의 2단계 인증과 앱 비밀번호를 확인하세요.");

        private final String host;
        private final String label;
        private final String idPrefix;
        private final String authHint;

        Server(String host, String label, String idPrefix, String authHint) {
            this.host = host;
            this.label = label;
            this.idPrefix = idPrefix;
            this.authHint = authHint;
        }
    }

    public List<EmailReceiptService.CollectedMail> fetchReceipts(Server server, String username, String appPassword) {
        Properties props = new Properties();
        props.put("mail.imaps.connectiontimeout", "10000");
        props.put("mail.imaps.timeout", "20000");
        Session session = Session.getInstance(props);

        try (Store store = session.getStore("imaps")) {
            // Google 앱 비밀번호는 4글자씩 띄어 보여주므로 공백을 지운다
            store.connect(server.host, PORT, username.trim(), appPassword.replaceAll("\\s", ""));
            Folder inbox = store.getFolder("INBOX");
            inbox.open(Folder.READ_ONLY);
            try {
                return scanInbox(server, inbox);
            } finally {
                inbox.close(false);
            }
        } catch (AuthenticationFailedException e) {
            // 401은 프론트에서 세션 만료로 처리하므로 메일 계정 인증 실패는 400으로 구분한다
            throw new MailSyncException(HttpStatus.BAD_REQUEST,
                    server.label + " 로그인에 실패했습니다. " + server.authHint, e);
        } catch (MessagingException e) {
            throw new MailSyncException(HttpStatus.BAD_GATEWAY, server.label + " IMAP 서버에 연결하지 못했습니다.", e);
        }
    }

    private List<EmailReceiptService.CollectedMail> scanInbox(Server server, Folder inbox) throws MessagingException {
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
            if (!ReceiptKeywords.matches(subject) && !ReceiptKeywords.matchesSender(message.getFrom())) {
                continue;
            }
            String externalId = server.idPrefix + uidValidity + ":" + uidFolder.getUID(message);
            mails.add(new EmailReceiptService.CollectedMail(
                    externalId,
                    formatSender(message.getFrom()),
                    subject,
                    null,
                    message.getReceivedDate() != null ? message.getReceivedDate().toInstant()
                            : message.getSentDate() != null ? message.getSentDate().toInstant() : null,
                    readBody(message)));
        }
        return mails;
    }

    // 영수증으로 판단한 메일만 본문을 내려받는다. text/plain을 먼저, 없으면 text/html. 읽지 못하면 제목·발신자만으로 추출한다
    private static String readBody(Message message) {
        try {
            String plain = findText(message, "text/plain");
            return plain != null ? plain : findText(message, "text/html");
        } catch (MessagingException | IOException e) {
            return null;
        }
    }

    private static String findText(Part part, String mimeType) throws MessagingException, IOException {
        if (part.isMimeType(mimeType) && !Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition())) {
            return part.getContent() instanceof String text ? text : null;
        }
        if (part.isMimeType("multipart/*") && part.getContent() instanceof Multipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) {
                String found = findText(multipart.getBodyPart(i), mimeType);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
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
