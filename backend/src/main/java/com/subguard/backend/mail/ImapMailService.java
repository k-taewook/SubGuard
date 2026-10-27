package com.subguard.backend.mail;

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
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.search.ComparisonTerm;
import jakarta.mail.search.ReceivedDateTerm;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;

// 네이버·Gmail 메일함에 IMAP(애플리케이션 비밀번호)으로 접속해 영수증 메일을 찾는다.
// 필터·자동 분류로 다른 메일함에 들어간 영수증도 찾도록 받은메일함과 사용자 메일함을 모두 본다
@Service
public class ImapMailService {

    private static final int PORT = 993;
    // Gmail API 검색과 같이 최근 1년 메일을 본다. 메일함 순서(번호)가 아니라 받은 날짜로 골라야
    // 메일이 많은 계정에서도 최근 영수증이 빠지지 않는다
    private static final Duration SCAN_PERIOD = Duration.ofDays(365);
    // 메일함마다 제목·발신자만 확인할 최대 메일 수(최근 순)와, 모든 메일함을 합쳐 본문까지 내려받을 최대 영수증 수
    static final int SCAN_LIMIT = 1000;
    static final int RECEIPT_LIMIT = 200;
    static final String INBOX = "INBOX";

    // 영수증이 들어 있을 리 없는 메일함(보낸·임시·휴지통·스팸 등). IMAP 특수 용도 표시가 없는 서버를 위해 이름으로도 거른다
    private static final Set<String> SKIP_ATTRIBUTES = Set.of(
            "\\sent", "\\drafts", "\\trash", "\\junk", "\\flagged", "\\important", "\\noselect", "\\nonexistent");
    private static final Pattern SKIP_NAMES = Pattern.compile(
            "^(sent( messages| mail| items)?|drafts?|trash|deleted( messages| items)?|junk( e-?mail)?|spam|bulk( mail)?|"
                    + "outbox|starred|important|보낸\\s?(메일|편지)함|보낸\\s?메일|임시\\s?(보관|저장)함|휴지통|"
                    + "스팸\\s?(메일|편지)함|내게\\s?쓴\\s?(메일|편지)함|별표\\s?편지함|중요\\s?편지함)$",
            Pattern.CASE_INSENSITIVE);

    // scanned: 제목·발신자를 확인한 메일 수, folders: 확인한 메일함 수
    public record FetchResult(List<EmailReceiptService.CollectedMail> mails, int scanned, int folders) {
    }

    // 메일함 이름(전체 경로, 마지막 이름)과 IMAP 특수 용도 표시(\Sent, \All 등)
    record FolderInfo(String fullName, String name, List<String> attributes, boolean holdsMessages) {
    }

    // 제목·발신자로 영수증 후보라고 본 메일(본문은 아직 내려받지 않음)
    record Found(String folder, long uidValidity, long uid, Instant receivedAt, String messageId) {
    }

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

    public FetchResult fetchReceipts(Server server, String username, String appPassword) {
        Properties props = new Properties();
        props.put("mail.imaps.connectiontimeout", "10000");
        props.put("mail.imaps.timeout", "20000");
        Session session = Session.getInstance(props);

        try (Store store = session.getStore("imaps")) {
            // Google 앱 비밀번호는 4글자씩 띄어 보여주므로 공백을 지운다
            store.connect(server.host, PORT, username.trim(), appPassword.replaceAll("\\s", ""));
            List<FolderInfo> all = new ArrayList<>();
            for (Folder folder : store.getDefaultFolder().list("*")) {
                all.add(infoOf(folder));
            }
            List<String> folders = pickFolders(all);
            // Gmail 전체보관함에는 내가 보낸 메일도 들어 있다
            boolean allMail = all.stream().anyMatch(f -> folders.contains(f.fullName()) && f.attributes().contains("\\all"));
            String self = username.trim().toLowerCase(Locale.ROOT);

            List<Found> found = new ArrayList<>();
            int scanned = 0;
            for (String name : folders) {
                scanned += scanFolder(store.getFolder(name), allMail ? self : null, found);
            }
            return new FetchResult(readReceipts(server, store, choose(found)), scanned, folders.size());
        } catch (AuthenticationFailedException e) {
            // 401은 프론트에서 세션 만료로 처리하므로 메일 계정 인증 실패는 400으로 구분한다
            throw new MailSyncException(HttpStatus.BAD_REQUEST,
                    server.label + " 로그인에 실패했습니다. " + server.authHint, e);
        } catch (MessagingException e) {
            throw new MailSyncException(HttpStatus.BAD_GATEWAY, server.label + " IMAP 서버에 연결하지 못했습니다.", e);
        }
    }

    private static FolderInfo infoOf(Folder folder) throws MessagingException {
        List<String> attributes = folder instanceof IMAPFolder imap
                ? Arrays.stream(imap.getAttributes()).map(a -> a.toLowerCase(Locale.ROOT)).toList() : List.of();
        return new FolderInfo(folder.getFullName(), folder.getName(), attributes,
                (folder.getType() & Folder.HOLDS_MESSAGES) != 0);
    }

    // Gmail처럼 전체보관함(\All)이 있으면 그것 하나만 본다(라벨마다 같은 메일이 또 나오므로).
    // 없으면(네이버) 받은메일함과 사용자가 만든 메일함 전부. 보낸·임시·휴지통·스팸 메일함은 뺀다
    static List<String> pickFolders(List<FolderInfo> folders) {
        for (FolderInfo f : folders) {
            if (f.holdsMessages() && f.attributes().contains("\\all")) {
                return List.of(f.fullName());
            }
        }
        List<String> picked = new ArrayList<>();
        for (FolderInfo f : folders) {
            boolean skip = !f.holdsMessages() || f.attributes().stream().anyMatch(SKIP_ATTRIBUTES::contains)
                    || SKIP_NAMES.matcher(f.name().strip()).matches();
            if (!skip) {
                picked.add(f.fullName());
            }
        }
        // 받은메일함을 맨 앞에 둔다(같은 메일이 여러 메일함에 있으면 받은메일함 것을 쓴다)
        picked.sort(Comparator.comparing((String n) -> !n.equalsIgnoreCase(INBOX)));
        return picked;
    }

    // 메일함 하나에서 최근 1년 메일의 제목·발신자를 보고 영수증 후보를 모은다. 확인한 메일 수를 돌려준다
    private static int scanFolder(Folder folder, String selfAddress, List<Found> found) throws MessagingException {
        folder.open(Folder.READ_ONLY);
        try {
            if (folder.getMessageCount() == 0) {
                return 0;
            }
            // 서버에서 날짜로 먼저 거르고(IMAP SEARCH SINCE), 그중 최근 메일부터 본다
            Message[] recent = folder.search(new ReceivedDateTerm(ComparisonTerm.GE,
                    Date.from(Instant.now().minus(SCAN_PERIOD))));
            Message[] messages = Arrays.copyOfRange(recent, Math.max(0, recent.length - SCAN_LIMIT), recent.length);
            FetchProfile profile = new FetchProfile();
            profile.add(FetchProfile.Item.ENVELOPE);
            profile.add(UIDFolder.FetchProfileItem.UID);
            folder.fetch(messages, profile);

            UIDFolder uidFolder = (UIDFolder) folder;
            long uidValidity = uidFolder.getUIDValidity();
            for (Message message : messages) {
                if (!ReceiptKeywords.matches(MailHeaders.subject(message.getSubject()))
                        && !ReceiptKeywords.matchesSender(message.getFrom())) {
                    continue;
                }
                if (selfAddress != null && isFrom(message, selfAddress)) {
                    continue;
                }
                String messageId = message instanceof MimeMessage mime ? mime.getMessageID() : null;
                found.add(new Found(folder.getFullName(), uidValidity, uidFolder.getUID(message), receivedAt(message),
                        messageId));
            }
            return messages.length;
        } finally {
            folder.close(false);
        }
    }

    private static boolean isFrom(Message message, String address) throws MessagingException {
        return message.getFrom() != null && message.getFrom().length > 0
                && message.getFrom()[0] instanceof InternetAddress from && from.getAddress() != null
                && from.getAddress().equalsIgnoreCase(address);
    }

    // 같은 메일(Message-ID)이 여러 메일함에 있으면 하나만(앞에 온 받은메일함 것을) 쓰고, 최근 순으로 RECEIPT_LIMIT개까지
    static List<Found> choose(List<Found> found) {
        Set<String> seen = new HashSet<>();
        List<Found> unique = new ArrayList<>();
        for (Found f : found) {
            if (f.messageId() == null || seen.add(f.messageId())) {
                unique.add(f);
            }
        }
        unique.sort(Comparator.comparing(Found::receivedAt, Comparator.nullsFirst(Comparator.naturalOrder())).reversed());
        return unique.subList(0, Math.min(RECEIPT_LIMIT, unique.size()));
    }

    // 받은메일함은 예전과 같은 ID(uidValidity:uid)를 써서 이미 저장된 메일과 겹치지 않게 하고, 다른 메일함은 이름을 붙인다
    static String externalId(Server server, Found f) {
        String folder = f.folder().equalsIgnoreCase(INBOX) ? "" : f.folder() + "/";
        return server.idPrefix + folder + f.uidValidity() + ":" + f.uid();
    }

    // 고른 영수증 후보의 본문을 메일함별로 내려받는다
    private static List<EmailReceiptService.CollectedMail> readReceipts(Server server, Store store, List<Found> chosen)
            throws MessagingException {
        Map<String, List<Found>> byFolder = new LinkedHashMap<>();
        for (Found f : chosen) {
            byFolder.computeIfAbsent(f.folder(), k -> new ArrayList<>()).add(f);
        }
        Map<Found, EmailReceiptService.CollectedMail> read = new LinkedHashMap<>();
        for (Map.Entry<String, List<Found>> entry : byFolder.entrySet()) {
            Folder folder = store.getFolder(entry.getKey());
            folder.open(Folder.READ_ONLY);
            try {
                UIDFolder uidFolder = (UIDFolder) folder;
                long[] uids = entry.getValue().stream().mapToLong(Found::uid).toArray();
                Message[] messages = uidFolder.getMessagesByUID(uids);
                for (int i = 0; i < messages.length; i++) {
                    Message message = messages[i];
                    if (message == null) {
                        continue;
                    }
                    Found f = entry.getValue().get(i);
                    read.put(f, new EmailReceiptService.CollectedMail(
                            externalId(server, f),
                            MailHeaders.sender(message.getFrom()),
                            MailHeaders.subject(message.getSubject()),
                            null,
                            f.receivedAt(),
                            readBody(message)));
                }
            } finally {
                folder.close(false);
            }
        }
        // 최근 순서를 지킨다
        return chosen.stream().map(read::get).filter(Objects::nonNull).toList();
    }

    private static Instant receivedAt(Message message) {
        try {
            return message.getReceivedDate() != null ? message.getReceivedDate().toInstant()
                    : message.getSentDate() != null ? message.getSentDate().toInstant() : null;
        } catch (MessagingException e) {
            return null;
        }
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
}
