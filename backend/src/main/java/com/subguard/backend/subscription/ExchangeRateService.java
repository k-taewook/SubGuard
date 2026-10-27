package com.subguard.backend.subscription;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;

// 외화 결제를 원화로 바꾸는 환율(외화 1단위당 원). Frankfurter(유럽중앙은행 기준 환율, 무료·API 키 없음)에서 받아
// 6시간 동안 기억한다. 받지 못하면 마지막으로 받은 환율을 쓰고, 한 번도 받지 못했으면 빈 환율(외화는 원화 합계에 넣지 않고 따로 표시)
@Service
public class ExchangeRateService {

    private static final Logger log = LoggerFactory.getLogger(ExchangeRateService.class);
    private static final String URL = "https://api.frankfurter.dev/v1";
    private static final Duration CACHE = Duration.ofHours(6);
    private static final Duration RETRY = Duration.ofMinutes(10);

    // krwPerUnit: 통화 → 1단위당 원(예: USD → 1325.28), date: 기준일. 받지 못했으면 비어 있다
    public record Rates(Map<String, BigDecimal> krwPerUnit, LocalDate date) {
        public static final Rates NONE = new Rates(Map.of(), null);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record FrankfurterResponse(String base, LocalDate date, Map<String, BigDecimal> rates) {
    }

    private final RestClient restClient;
    private Rates cached = Rates.NONE;
    private Instant fetchedAt;

    public ExchangeRateService() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.restClient = RestClient.builder().baseUrl(URL).requestFactory(factory).build();
    }

    public synchronized Rates current() {
        if (fetchedAt != null && fetchedAt.isAfter(Instant.now().minus(CACHE))) {
            return cached;
        }
        try {
            // 원화를 기준으로 받으면 모든 통화가 '1원당 외화'로 오므로 뒤집어 '외화 1단위당 원'으로 쓴다
            FrankfurterResponse response = restClient.get().uri("/latest?base=KRW").retrieve()
                    .body(FrankfurterResponse.class);
            if (response != null && response.rates() != null && !response.rates().isEmpty()) {
                cached = new Rates(invert(response.rates()), response.date());
                fetchedAt = Instant.now();
                return cached;
            }
        } catch (RestClientException e) {
            log.warn("환율을 받아오지 못해 {}를 씁니다: {}", cached.date() == null ? "외화 별도 표시" : "마지막 환율",
                    e.getMessage());
        }
        // 실패하면 요청마다 다시 부르지 않고 10분 뒤에 다시 시도한다
        fetchedAt = Instant.now().minus(CACHE).plus(RETRY);
        return cached;
    }

    static Map<String, BigDecimal> invert(Map<String, BigDecimal> perKrw) {
        Map<String, BigDecimal> krwPerUnit = new TreeMap<>();
        perKrw.forEach((currency, rate) -> {
            if (rate != null && rate.signum() > 0) {
                krwPerUnit.put(currency, BigDecimal.ONE.divide(rate, 2, RoundingMode.HALF_UP));
            }
        });
        return krwPerUnit;
    }
}
