package com.subguard.backend.mail;

import com.subguard.backend.mail.ImapMailService.FolderInfo;
import com.subguard.backend.mail.ImapMailService.Found;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ImapFoldersTest {

    private static FolderInfo folder(String name, String... attributes) {
        return new FolderInfo(name, name.contains("/") ? name.substring(name.lastIndexOf('/') + 1) : name,
                List.of(attributes), true);
    }

    @Test
    void naverScansInboxAndUserFoldersButNotSentTrashSpam() {
        List<String> picked = ImapMailService.pickFolders(List.of(
                folder("Sent Messages", "\\sent"), folder("결제·쇼핑"), folder("INBOX"), folder("Drafts"),
                folder("Deleted Messages"), folder("Junk"), folder("보낸메일함"), folder("스팸메일함"), folder("휴지통"),
                folder("내게쓴메일함"), folder("영수증/카카오페이"),
                new FolderInfo("상위폴더", "상위폴더", List.of("\\noselect"), false)));

        // 받은메일함을 맨 앞에, 사용자가 만든 메일함(하위 메일함 포함)은 모두
        assertEquals(List.of("INBOX", "결제·쇼핑", "영수증/카카오페이"), picked);
    }

    @Test
    void gmailUsesOnlyAllMailBecauseLabelsRepeatTheSameMail() {
        List<String> picked = ImapMailService.pickFolders(List.of(
                folder("INBOX"), folder("영수증"), folder("[Gmail]/전체보관함", "\\all"),
                folder("[Gmail]/보낸편지함", "\\sent"), folder("[Gmail]/스팸함", "\\junk")));
        assertEquals(List.of("[Gmail]/전체보관함"), picked);
    }

    @Test
    void sameMailInSeveralFoldersIsReadOnceNewestFirst() {
        Instant oct = Instant.parse("2026-10-23T05:30:00Z");
        Instant sep = Instant.parse("2026-09-23T05:28:15Z");
        List<Found> found = List.of(
                new Found("INBOX", 1, 10, sep, "<a@kakaopay>"),
                new Found("결제·쇼핑", 2, 5, oct, "<b@kakaopay>"),
                // 받은메일함에도 있고 사용자 메일함에도 복사된 메일
                new Found("결제·쇼핑", 2, 4, sep, "<a@kakaopay>"));

        List<Found> chosen = ImapMailService.choose(found);
        assertEquals(2, chosen.size());
        assertEquals(oct, chosen.get(0).receivedAt());
        assertEquals("INBOX", chosen.get(1).folder());
    }

    @Test
    void receiptLimitKeepsNewest() {
        List<Found> found = new ArrayList<>();
        for (int i = 0; i < ImapMailService.RECEIPT_LIMIT + 5; i++) {
            found.add(new Found("INBOX", 1, i, Instant.parse("2026-01-01T00:00:00Z").plusSeconds(i * 3600L), "<" + i + ">"));
        }
        List<Found> chosen = ImapMailService.choose(found);
        assertEquals(ImapMailService.RECEIPT_LIMIT, chosen.size());
        assertEquals(ImapMailService.RECEIPT_LIMIT + 4, chosen.get(0).uid());
    }

    @Test
    void inboxKeepsOldIdFormatAndOtherFoldersAddFolderName() {
        assertEquals("777:10", ImapMailService.externalId(ImapMailService.Server.NAVER,
                new Found("INBOX", 777, 10, null, null)));
        assertEquals("결제·쇼핑/888:5", ImapMailService.externalId(ImapMailService.Server.NAVER,
                new Found("결제·쇼핑", 888, 5, null, null)));
        assertEquals("imap:[Gmail]/All Mail/1:2", ImapMailService.externalId(ImapMailService.Server.GMAIL,
                new Found("[Gmail]/All Mail", 1, 2, null, null)));
    }
}
