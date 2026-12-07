package com.microServicioEvento.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;
import com.ticketya.http.HttpClientFactory;

@Configuration
public class AppConfig {
    @Bean
    public RestTemplate restTemplate(
            @Value("${ticketya.internal.key}") String claveInterna,
            @Value("${ticketya.http.connect-timeout-ms:2000}") int connectTimeout,
            @Value("${ticketya.http.read-timeout-ms:5000}") int readTimeout,
            @Value("${ticketya.http.get-retries:1}") int getRetries,
            @Value("${ticketya.http.retry-delay-ms:150}") long retryDelayMs,
            @Value("${ticketya.cb.fallos:3}") int circuitFallos,
            @Value("${ticketya.cb.pausa-ms:10000}") long circuitPausaMs) {
        return HttpClientFactory.restTemplate(
                claveInterna, connectTimeout, readTimeout,
                getRetries, retryDelayMs, circuitFallos, circuitPausaMs);
    }
}
