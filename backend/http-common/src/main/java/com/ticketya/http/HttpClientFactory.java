package com.ticketya.http;

import org.slf4j.MDC;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

/** Configuracion HTTP compartida sin dependencias de los servicios de negocio */
public final class HttpClientFactory {

    private HttpClientFactory() {
    }

    public static SimpleClientHttpRequestFactory requestFactory(
            int connectTimeout, int readTimeout) {

        if (connectTimeout <= 0 || readTimeout <= 0) {
            throw new IllegalArgumentException(
                    "Los timeouts HTTP deben ser mayores que cero");
        }

        SimpleClientHttpRequestFactory factory =
                new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);
        return factory;
    }

    // Cliente consulta endpoints publicos y no necesita una clave interna
    public static ClientHttpRequestInterceptor traceInterceptor() {
        return (request, body, execution) -> {
            propagarTraza(request);
            return execution.execute(request, body);
        };
    }

    // Evento y Ticket usan su propia clave para las llamadas entre servicios
    private static ClientHttpRequestInterceptor internalHeadersInterceptor(
            String claveInterna) {
        return (request, body, execution) -> {
            request.getHeaders().set("X-TicketYa-Internal", claveInterna);
            propagarTraza(request);
            return execution.execute(request, body);
        };
    }

    private static void propagarTraza(HttpRequest request) {
        String traceId = MDC.get("traceId");
        if (traceId != null) {
            request.getHeaders().set("X-Trace-Id", traceId);
        }
    }

    public static RestTemplate restTemplate(
            String claveInterna, int connectTimeout, int readTimeout,
            int getRetries, long retryDelayMs, int circuitFallos,
            long circuitPausaMs) {

        RestTemplate restTemplate = new RestTemplate(
                requestFactory(connectTimeout, readTimeout));

        restTemplate.getInterceptors().add(
                internalHeadersInterceptor(claveInterna));
        // El circuito observa el resultado final de los reintentos GET
        restTemplate.getInterceptors().add(
                new CircuitBreakerGetInterceptor(circuitFallos, circuitPausaMs));
        restTemplate.getInterceptors().add(
                new ReintentoGetInterceptor(getRetries, retryDelayMs));

        return restTemplate;
    }
}
