package com.microservicioticket.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;
import com.ticketya.http.HttpClientFactory;
import com.ticketya.security.InternalLink;
import java.util.Map;

@Configuration
public class AppConfig {
    @Bean
    public RestTemplate restTemplate(
            @Value("${ticketya.internal.ticket-evento.key:}") String keyTicketEvento,
            @Value("${ticketya.internal.ticket-cliente.key:}") String keyTicketCliente,
            @Value("${ticketya.internal.ticket-lugar.key:}") String keyTicketLugar,
            @Value("${ticketya.evento.url:${TICKETYA_EVENTO_URL:http://localhost:8082}}") String eventoUrl,
            @Value("${ticketya.cliente.url:${TICKETYA_CLIENTE_URL:http://localhost:8081}}") String clienteUrl,
            @Value("${ticketya.lugar.url:${TICKETYA_LUGAR_URL:http://localhost:8083}}") String lugarUrl,
            @Value("${ticketya.http.connect-timeout-ms:2000}") int connectTimeout,
            @Value("${ticketya.http.read-timeout-ms:5000}") int readTimeout,
            @Value("${ticketya.http.get-retries:1}") int getRetries,
            @Value("${ticketya.http.retry-delay-ms:150}") long retryDelayMs,
            @Value("${ticketya.cb.fallos:3}") int circuitFallos,
            @Value("${ticketya.cb.pausa-ms:10000}") long circuitPausaMs) {
        return HttpClientFactory.restTemplate(
                Map.of(
                        InternalLink.TICKET_EVENTO, new HttpClientFactory.Destination(eventoUrl, keyTicketEvento),
                        InternalLink.TICKET_CLIENTE, new HttpClientFactory.Destination(clienteUrl, keyTicketCliente),
                        InternalLink.TICKET_LUGAR, new HttpClientFactory.Destination(lugarUrl, keyTicketLugar)),
                connectTimeout, readTimeout,
                getRetries, retryDelayMs, circuitFallos, circuitPausaMs);
    }
}
