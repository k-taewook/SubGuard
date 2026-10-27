package com.subguard.backend.ai;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

// ai-service의 /extract를 호출해 메일 본문에서 가맹점·금액·결제일을 받아온다. 본문은 전달만 하고 저장하지 않는다
@Component
public class AiServiceClient {

    private final RestClient restClient;

    public AiServiceClient(@Value("${app.ai-service-url}") String baseUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        // 첫 요청 때 NER 모델을 불러오느라 시간이 걸릴 수 있다
        factory.setReadTimeout(Duration.ofSeconds(60));
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    public record ExtractRequest(String sender, String subject, String body, Instant receivedAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Entity(String text, String label, int start, int end, String source) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ExtractResult(String merchant, String merchantSource, BigDecimal amount, String currency,
                                LocalDate billedOn, String billedOnSource, LocalDate nextBillingOn,
                                String mailType, String mailTypeEvidence, String text, List<Entity> entities,
                                boolean nerAvailable) {
    }

    public record NormalizeRequest(List<String> names) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record NormalizedName(String raw, String normalized, String category, boolean subscription,
                                 String method) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record NormalizeResponse(List<NormalizedName> results) {
    }

    // 가맹점명 목록을 정규화한다(입력 순서 그대로 돌려받음)
    public List<NormalizedName> normalize(List<String> names) {
        if (names.isEmpty()) {
            return List.of();
        }
        try {
            NormalizeResponse response = restClient.post().uri("/normalize").body(new NormalizeRequest(names))
                    .retrieve().body(NormalizeResponse.class);
            return response == null || response.results() == null ? List.of() : response.results();
        } catch (RestClientException e) {
            throw new AiServiceUnavailableException(e);
        }
    }

    public record PaymentSeries(String key, List<LocalDate> dates) {
    }

    public record PeriodicityRequest(List<PaymentSeries> series) {
    }

    // cycle: WEEKLY/MONTHLY/QUARTERLY/YEARLY, null이면 결제가 한 번뿐이거나 간격이 일정하지 않음
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Periodicity(String key, String cycle, Double intervalDays, int intervals, int matched,
                              double regularity, LocalDate nextOn) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PeriodicityResponse(List<Periodicity> results) {
    }

    // 서비스별 결제 날짜 목록으로 결제 주기를 판별한다(입력 순서 그대로 돌려받음)
    public List<Periodicity> periodicity(List<PaymentSeries> series) {
        if (series.isEmpty()) {
            return List.of();
        }
        try {
            PeriodicityResponse response = restClient.post().uri("/periodicity")
                    .body(new PeriodicityRequest(series)).retrieve().body(PeriodicityResponse.class);
            return response == null || response.results() == null ? List.of() : response.results();
        } catch (RestClientException e) {
            throw new AiServiceUnavailableException(e);
        }
    }

    public ExtractResult extract(ExtractRequest request) {
        try {
            return restClient.post().uri("/extract").body(request).retrieve().body(ExtractResult.class);
        } catch (RestClientException e) {
            throw new AiServiceUnavailableException(e);
        }
    }
}
