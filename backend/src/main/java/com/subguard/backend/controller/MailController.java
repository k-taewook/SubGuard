package com.subguard.backend.controller;

import com.subguard.backend.domain.EmailReceipt;
import com.subguard.backend.domain.User;
import com.subguard.backend.mail.EmailReceiptService;
import com.subguard.backend.mail.GmailService;
import com.subguard.backend.mail.ImapMailService;
import com.subguard.backend.mail.MailSyncException;
import com.subguard.backend.service.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/mail")
public class MailController {

    private final UserService userService;
    private final EmailReceiptService receiptService;
    private final GmailService gmailService;
    private final ImapMailService imapMailService;
    private final OAuth2AuthorizedClientService authorizedClientService;

    public MailController(UserService userService,
                          EmailReceiptService receiptService,
                          GmailService gmailService,
                          ImapMailService imapMailService,
                          OAuth2AuthorizedClientService authorizedClientService) {
        this.userService = userService;
        this.receiptService = receiptService;
        this.gmailService = gmailService;
        this.imapMailService = imapMailService;
        this.authorizedClientService = authorizedClientService;
    }

    public record ReceiptResponse(Long id, EmailReceipt.Provider provider, String sender, String subject,
                                  String snippet, Instant receivedAt, String merchant, BigDecimal amount,
                                  String currency, LocalDate billedOn, LocalDate nextBillingOn, String mailType) {
        static ReceiptResponse from(EmailReceipt r) {
            return new ReceiptResponse(r.getId(), r.getProvider(), r.getSender(), r.getSubject(),
                    r.getSnippet(), r.getReceivedAt(), r.getMerchant(), r.getAmount(), r.getCurrency(),
                    r.getBilledOn(), r.getNextBillingOn(), r.getMailType());
        }
    }

    // folders: 확인한 메일함 수(Gmail API는 0), scanned: 제목·발신자를 확인한 메일 수, fetched: 그중 영수증 후보로 본문까지 읽은 메일 수
    public record SyncResponse(EmailReceipt.Provider provider, int folders, int scanned, int fetched, int saved,
                               int extracted, int ignored, boolean aiAvailable,
                               List<EmailReceiptService.IgnoredMail> ignoredMails) {
        static SyncResponse of(EmailReceipt.Provider provider, int folders, int scanned, int fetched,
                               EmailReceiptService.SaveResult result) {
            return new SyncResponse(provider, folders, scanned, fetched, result.saved(), result.extracted(),
                    result.ignored(), result.aiAvailable(), result.ignoredMails());
        }
    }

    public record ImapCredentials(@NotBlank String username, @NotBlank String appPassword) {
    }

    @GetMapping("/receipts")
    public List<ReceiptResponse> receipts(Authentication authentication) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        return receiptService.list(user).stream().map(ReceiptResponse::from).toList();
    }

    @PostMapping("/gmail/sync")
    public SyncResponse syncGmail(Authentication authentication) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        if (UserService.isGuest(authentication)) {
            // 게스트에게 401을 주면 로그인 화면으로 튕기므로 400으로 안내한다
            throw new MailSyncException(HttpStatus.BAD_REQUEST,
                    "게스트는 Google 로그인 연동이 없습니다. 아래 'Gmail 앱 비밀번호로 가져오기'를 이용하세요.");
        }
        OAuth2AuthorizedClient client = authorizedClientService.loadAuthorizedClient("google", authentication.getName());
        OAuth2AccessToken token = client == null ? null : client.getAccessToken();
        if (token == null || (token.getExpiresAt() != null && token.getExpiresAt().isBefore(Instant.now()))) {
            throw new MailSyncException(HttpStatus.UNAUTHORIZED, "Google 인증이 만료되었습니다. 다시 로그인해주세요.");
        }
        List<EmailReceiptService.CollectedMail> mails = gmailService.fetchReceipts(token.getTokenValue());
        EmailReceiptService.SaveResult result = receiptService.saveNew(user, EmailReceipt.Provider.GMAIL, mails);
        // Gmail은 서버에서 검색어로 거른 메일만 받으므로 확인한 수와 읽은 수가 같다
        return SyncResponse.of(EmailReceipt.Provider.GMAIL, 0, mails.size(), mails.size(), result);
    }

    @PostMapping("/gmail-imap/sync")
    public SyncResponse syncGmailImap(Authentication authentication, @Valid @RequestBody ImapCredentials credentials) {
        return syncImap(authentication, ImapMailService.Server.GMAIL, EmailReceipt.Provider.GMAIL, credentials);
    }

    @PostMapping("/naver/sync")
    public SyncResponse syncNaver(Authentication authentication, @Valid @RequestBody ImapCredentials credentials) {
        return syncImap(authentication, ImapMailService.Server.NAVER, EmailReceipt.Provider.NAVER, credentials);
    }

    private SyncResponse syncImap(Authentication authentication, ImapMailService.Server server,
                                  EmailReceipt.Provider provider, ImapCredentials credentials) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        ImapMailService.FetchResult fetched =
                imapMailService.fetchReceipts(server, credentials.username(), credentials.appPassword());
        return SyncResponse.of(provider, fetched.folders(), fetched.scanned(), fetched.mails().size(),
                receiptService.saveNew(user, provider, fetched.mails()));
    }

    @ExceptionHandler(MailSyncException.class)
    public ResponseEntity<Map<String, String>> handleSyncError(MailSyncException e) {
        return ResponseEntity.status(e.getStatus()).body(Map.of("message", e.getMessage()));
    }
}
