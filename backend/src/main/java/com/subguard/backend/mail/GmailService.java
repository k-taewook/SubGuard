package com.subguard.backend.mail;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.HtmlUtils;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Service
public class GmailService {

    private static final Logger log = LoggerFactory.getLogger(GmailService.class);
    private static final int MAX_RESULTS = 30;

    private final RestClient restClient = RestClient.create("https://gmail.googleapis.com/gmail/v1");

    public List<EmailReceiptService.CollectedMail> fetchReceipts(String accessToken) {
        try {
            MessageList list = restClient.get()
                    .uri(b -> b.path("/users/me/messages")
                            .queryParam("q", ReceiptKeywords.gmailQuery())
                            .queryParam("maxResults", MAX_RESULTS)
                            .build())
                    .headers(h -> h.setBearerAuth(accessToken))
                    .retrieve()
                    .body(MessageList.class);

            List<EmailReceiptService.CollectedMail> mails = new ArrayList<>();
            if (list == null || list.messages() == null) {
                return mails;
            }
            for (MessageRef ref : list.messages()) {
                GmailMessage message = restClient.get()
                        .uri("/users/me/messages/{id}?format=metadata&metadataHeaders=From&metadataHeaders=Subject", ref.id())
                        .headers(h -> h.setBearerAuth(accessToken))
                        .retrieve()
                        .body(GmailMessage.class);
                if (message != null) {
                    mails.add(toCollected(message));
                }
            }
            return mails;
        } catch (HttpClientErrorException.Unauthorized e) {
            throw new MailSyncException(HttpStatus.UNAUTHORIZED, "Google 인증이 만료되었습니다. 다시 로그인해주세요.", e);
        } catch (HttpClientErrorException.Forbidden e) {
            log.warn("Gmail API 403 응답: {}", e.getResponseBodyAsString());
            throw new MailSyncException(HttpStatus.FORBIDDEN,
                    "Gmail API 접근이 거부되었습니다. Google Cloud Console의 Gmail API 사용 설정과 gmail.readonly 권한 동의를 확인하세요.", e);
        } catch (RestClientException e) {
            throw new MailSyncException(HttpStatus.BAD_GATEWAY, "Gmail 서버와 통신 중 오류가 발생했습니다.", e);
        }
    }

    static EmailReceiptService.CollectedMail toCollected(GmailMessage message) {
        String sender = null;
        String subject = null;
        if (message.payload() != null && message.payload().headers() != null) {
            for (Header header : message.payload().headers()) {
                if ("From".equalsIgnoreCase(header.name())) {
                    sender = header.value();
                } else if ("Subject".equalsIgnoreCase(header.name())) {
                    subject = header.value();
                }
            }
        }
        Instant receivedAt = message.internalDate() == null ? null : Instant.ofEpochMilli(Long.parseLong(message.internalDate()));
        String snippet = message.snippet() == null ? null : HtmlUtils.htmlUnescape(message.snippet());
        return new EmailReceiptService.CollectedMail(message.id(), sender, subject, snippet, receivedAt);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record MessageList(List<MessageRef> messages) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record MessageRef(String id) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GmailMessage(String id, String snippet, String internalDate, Payload payload) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Payload(List<Header> headers) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Header(String name, String value) {
    }
}
