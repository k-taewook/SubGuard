package com.subguard.backend.controller;

import com.subguard.backend.domain.EmailReceipt;
import com.subguard.backend.domain.User;
import com.subguard.backend.mail.EmailReceiptService;
import com.subguard.backend.mail.GmailService;
import com.subguard.backend.mail.MailSyncException;
import com.subguard.backend.mail.NaverMailService;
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

import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/mail")
public class MailController {

    private final UserService userService;
    private final EmailReceiptService receiptService;
    private final GmailService gmailService;
    private final NaverMailService naverMailService;
    private final OAuth2AuthorizedClientService authorizedClientService;

    public MailController(UserService userService,
                          EmailReceiptService receiptService,
                          GmailService gmailService,
                          NaverMailService naverMailService,
                          OAuth2AuthorizedClientService authorizedClientService) {
        this.userService = userService;
        this.receiptService = receiptService;
        this.gmailService = gmailService;
        this.naverMailService = naverMailService;
        this.authorizedClientService = authorizedClientService;
    }

    public record ReceiptResponse(Long id, EmailReceipt.Provider provider, String sender, String subject,
                                  String snippet, Instant receivedAt) {
        static ReceiptResponse from(EmailReceipt r) {
            return new ReceiptResponse(r.getId(), r.getProvider(), r.getSender(), r.getSubject(),
                    r.getSnippet(), r.getReceivedAt());
        }
    }

    public record SyncResponse(EmailReceipt.Provider provider, int fetched, int saved) {
    }

    public record NaverCredentials(@NotBlank String username, @NotBlank String appPassword) {
    }

    @GetMapping("/receipts")
    public List<ReceiptResponse> receipts(Authentication authentication) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        return receiptService.list(user).stream().map(ReceiptResponse::from).toList();
    }

    @PostMapping("/gmail/sync")
    public SyncResponse syncGmail(Authentication authentication) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        OAuth2AuthorizedClient client = authorizedClientService.loadAuthorizedClient("google", authentication.getName());
        OAuth2AccessToken token = client == null ? null : client.getAccessToken();
        if (token == null || (token.getExpiresAt() != null && token.getExpiresAt().isBefore(Instant.now()))) {
            throw new MailSyncException(HttpStatus.UNAUTHORIZED, "Google 인증이 만료되었습니다. 다시 로그인해주세요.");
        }
        List<EmailReceiptService.CollectedMail> mails = gmailService.fetchReceipts(token.getTokenValue());
        int saved = receiptService.saveNew(user, EmailReceipt.Provider.GMAIL, mails);
        return new SyncResponse(EmailReceipt.Provider.GMAIL, mails.size(), saved);
    }

    @PostMapping("/naver/sync")
    public SyncResponse syncNaver(Authentication authentication, @Valid @RequestBody NaverCredentials credentials) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        List<EmailReceiptService.CollectedMail> mails =
                naverMailService.fetchReceipts(credentials.username(), credentials.appPassword());
        int saved = receiptService.saveNew(user, EmailReceipt.Provider.NAVER, mails);
        return new SyncResponse(EmailReceipt.Provider.NAVER, mails.size(), saved);
    }

    @ExceptionHandler(MailSyncException.class)
    public ResponseEntity<Map<String, String>> handleSyncError(MailSyncException e) {
        return ResponseEntity.status(e.getStatus()).body(Map.of("message", e.getMessage()));
    }
}
