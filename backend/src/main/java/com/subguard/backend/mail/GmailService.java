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
import org.springframework.web.util.UriBuilder;

import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class GmailService {

    private static final Logger log = LoggerFactory.getLogger(GmailService.class);
    // 갱신·해지·체험 종료 안내까지 넓게 가져오므로 30건에서 늘렸다(관련 없는 메일은 분류 후 저장하지 않음)
    private static final int MAX_RESULTS = 200;
    private static final Pattern CHARSET = Pattern.compile("charset=\"?([\\w.:-]+)\"?", Pattern.CASE_INSENSITIVE);

    private final RestClient restClient = RestClient.create("https://gmail.googleapis.com/gmail/v1");

    public List<EmailReceiptService.CollectedMail> fetchReceipts(String accessToken) {
        try {
            MessageList list = restClient.get()
                    .uri(GmailService::messagesUri)
                    .headers(h -> h.setBearerAuth(accessToken))
                    .retrieve()
                    .body(MessageList.class);

            List<EmailReceiptService.CollectedMail> mails = new ArrayList<>();
            if (list == null || list.messages() == null) {
                return mails;
            }
            for (MessageRef ref : list.messages()) {
                // 정보 추출에 본문이 필요해 full 형식으로 받는다(본문은 저장하지 않음)
                GmailMessage message = restClient.get()
                        .uri("/users/me/messages/{id}?format=full", ref.id())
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

    // 검색어의 {A B}(OR) 중괄호를 URI 템플릿 변수로 해석하지 않도록 검색어는 변수 값으로 넘겨 그대로 인코딩되게 한다
    static URI messagesUri(UriBuilder builder) {
        return builder.path("/users/me/messages")
                .queryParam("q", "{q}")
                .queryParam("maxResults", MAX_RESULTS)
                .build(ReceiptKeywords.gmailQuery());
    }

    static EmailReceiptService.CollectedMail toCollected(GmailMessage message) {
        String sender = null;
        String subject = null;
        if (message.payload() != null && message.payload().headers() != null) {
            for (Header header : message.payload().headers()) {
                if ("From".equalsIgnoreCase(header.name())) {
                    sender = MailHeaders.sender(header.value());
                } else if ("Subject".equalsIgnoreCase(header.name())) {
                    subject = MailHeaders.subject(header.value());
                }
            }
        }
        Instant receivedAt = message.internalDate() == null ? null : Instant.ofEpochMilli(Long.parseLong(message.internalDate()));
        String snippet = message.snippet() == null ? null : HtmlUtils.htmlUnescape(message.snippet());
        return new EmailReceiptService.CollectedMail(message.id(), sender, subject, snippet, receivedAt,
                extractBody(message.payload()));
    }

    // 여러 파트로 나뉜 메일에서 text/plain을 먼저, 없으면 text/html을 찾는다
    static String extractBody(Payload payload) {
        String plain = findPart(payload, "text/plain");
        return plain != null ? plain : findPart(payload, "text/html");
    }

    private static String findPart(Payload part, String mimeType) {
        if (part == null) {
            return null;
        }
        if (part.mimeType() != null && part.mimeType().toLowerCase(Locale.ROOT).startsWith(mimeType)
                && part.body() != null && part.body().data() != null) {
            try {
                return new String(Base64.getUrlDecoder().decode(part.body().data()), charsetOf(part));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        if (part.parts() != null) {
            for (Payload child : part.parts()) {
                String found = findPart(child, mimeType);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    // 국내 메일은 EUC-KR로 오는 경우가 있어 파트의 Content-Type 헤더에서 문자셋을 읽는다
    private static Charset charsetOf(Payload part) {
        if (part.headers() != null) {
            for (Header header : part.headers()) {
                if ("Content-Type".equalsIgnoreCase(header.name()) && header.value() != null) {
                    Matcher m = CHARSET.matcher(header.value());
                    if (m.find()) {
                        try {
                            return Charset.forName(m.group(1));
                        } catch (IllegalArgumentException e) {
                            return StandardCharsets.UTF_8;
                        }
                    }
                }
            }
        }
        return StandardCharsets.UTF_8;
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
    record Payload(List<Header> headers, String mimeType, Body body, List<Payload> parts) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Body(String data) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Header(String name, String value) {
    }
}
