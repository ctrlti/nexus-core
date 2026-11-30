package com.tsimafei.nexus_core.finance.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class NbpExchangeRateService {

    private static final Logger log = LoggerFactory.getLogger(NbpExchangeRateService.class);
    private static final String NBP_API_URL = "https://api.nbp.pl/api/exchangerates/rates/A/{code}/?format=json";

    private final RestTemplate restTemplate;
    private final String urlTemplate;
    // Last rate fetched per currency, used when NBP is down
    private final Map<String, BigDecimal> lastKnownRates = new ConcurrentHashMap<>();

    public NbpExchangeRateService() {
        this(NBP_API_URL, Duration.ofSeconds(3), Duration.ofSeconds(5));
    }

    NbpExchangeRateService(String urlTemplate, Duration connectTimeout, Duration readTimeout) {
        // The bot handles updates in one thread, so a hanging request must not block it
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);
        this.restTemplate = new RestTemplate(factory);
        this.urlTemplate = urlTemplate;
    }

    public BigDecimal getRate(String currencyCode) {
        if ("PLN".equalsIgnoreCase(currencyCode)) {
            return BigDecimal.ONE;
        }

        String code = currencyCode.toUpperCase();
        try {
            String url = urlTemplate.replace("{code}", code.toLowerCase());
            Map<?, ?> response = restTemplate.getForObject(url, Map.class);

            if (response != null && response.get("rates") instanceof List<?> rates && !rates.isEmpty()
                    && rates.get(0) instanceof Map<?, ?> rateData && rateData.get("mid") != null) {
                BigDecimal rate = new BigDecimal(rateData.get("mid").toString());
                lastKnownRates.put(code, rate);
                return rate;
            }
            log.warn("Unexpected NBP response for currency: {}", code);
        } catch (Exception e) {
            log.error("Failed to fetch NBP rate for currency: {}", code, e);
        }

        return lastKnownRates.getOrDefault(code, BigDecimal.ZERO);
    }
}
