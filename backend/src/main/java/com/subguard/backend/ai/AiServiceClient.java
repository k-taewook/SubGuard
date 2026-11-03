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
import java.util.Map;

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

    public record AnomalyPayment(LocalDate date, BigDecimal amount, String currency, String source, String origin) {
    }

    public record AnomalyCancellation(LocalDate received, LocalDate endsOn, boolean trial) {
    }

    // known: 구독 서비스 사전에 있는 서비스, payments: 같은 결제를 한 번으로 센 결제, rawPayments: 합치기 전 결제
    public record AnomalySubscription(String name, String category, boolean known, String status, String cycle,
                                      List<AnomalyPayment> payments, List<AnomalyPayment> rawPayments,
                                      List<AnomalyCancellation> cancellations, List<LocalDate> trialMails,
                                      BigDecimal scheduledAmount, LocalDate scheduledOn) {
    }

    // coverage: 출처(GMAIL·NAVER·CSV)마다 가장 오래된 데이터 날짜
    public record AnomalyRequest(LocalDate today, Map<String, LocalDate> coverage,
                                 List<AnomalySubscription> subscriptions) {
    }

    // type: PRICE_INCREASE·PRICE_DECREASE·PRICE_CHANGE_SCHEDULED·PAID_AFTER_CANCEL·TRIAL_CONVERTED·TRIAL_ENDING·
    // DUPLICATE·NEW_SUBSCRIPTION·NEW_RECURRING, severity: HIGH·MEDIUM·LOW
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Alert(String name, String type, String severity, LocalDate date, String title, String detail,
                        BigDecimal amount, BigDecimal previousAmount, String currency) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AnomalyResponse(List<Alert> alerts) {
    }

    // 구독별 결제 시계열로 이상결제를 찾는다(심각한 것·최근 것 먼저)
    public List<Alert> anomalies(AnomalyRequest request) {
        if (request.subscriptions().isEmpty()) {
            return List.of();
        }
        try {
            AnomalyResponse response = restClient.post().uri("/anomalies").body(request).retrieve()
                    .body(AnomalyResponse.class);
            return response == null || response.alerts() == null ? List.of() : response.alerts();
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
