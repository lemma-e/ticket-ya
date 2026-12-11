package com.ticketya.http;

import com.ticketya.security.InternalLink;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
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
                new SimpleClientHttpRequestFactory() {
                    @Override
                    protected void prepareConnection(HttpURLConnection connection, String method)
                            throws IOException {
                        super.prepareConnection(connection, method);
                        connection.setInstanceFollowRedirects(false);
                    }
                };
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);
        return factory;
    }

    // Cliente consulta endpoints publicos y no necesita una clave interna
    public static ClientHttpRequestInterceptor traceInterceptor() {
        return (request, body, execution) -> {
            request.getHeaders().remove(InternalLink.HEADER);
            propagarTraza(request);
            return execution.execute(request, body);
        };
    }

    /** No credential in toString, and no path/userinfo/query/fragment in the configured origin. */
    public static final class Destination {
        private final String origin;
        private final String key;

        public Destination(String baseUrl, String key) {
            URI uri = URI.create(baseUrl);
            this.origin = originOf(uri);
            if (origin == null || uri.getRawQuery() != null
                    || !(uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))) {
                throw new IllegalArgumentException("Invalid internal service origin");
            }
            this.key = key;
        }
    }

    private static String originOf(URI uri) {
        if (uri.getScheme() == null || uri.getHost() == null || uri.getRawUserInfo() != null
                || uri.getRawFragment() != null) return null;
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) return null;
        int port = uri.getPort() == -1 ? (scheme.equals("https") ? 443 : 80) : uri.getPort();
        if (port < 1 || port > 65535) return null;
        return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) + ":" + port;
    }

    private static ClientHttpRequestInterceptor internalHeadersInterceptor(
            Map<InternalLink, Destination> configured) {
        Map<InternalLink, Destination> destinations = Map.copyOf(configured);
        Set<String> origins = new HashSet<>();
        for (Destination destination : destinations.values()) {
            if (!origins.add(destination.origin)) {
                throw new IllegalArgumentException("Duplicate internal service origin");
            }
        }
        InternalLink.requireDistinct(destinations.values().stream().map(d -> d.key).toArray(String[]::new));
        return (request, body, execution) -> {
            // Do not trust an application-supplied internal header.
            request.getHeaders().remove(InternalLink.HEADER);
            String origin = originOf(request.getURI());
            for (var entry : destinations.entrySet()) {
                Destination destination = entry.getValue();
                if (destination.origin.equals(origin)
                        && entry.getKey().permits(request.getMethod().name(), request.getURI().getRawPath())
                        && destination.key != null && !destination.key.isBlank()) {
                    request.getHeaders().set(InternalLink.HEADER, destination.key);
                    break;
                }
            }
            propagarTraza(request);
            var response = execution.execute(request, body);
            // A 3xx is never a successful internal business operation.
            try {
                if (response.getStatusCode().is3xxRedirection()) {
                    throw new IOException("Unexpected redirect from service");
                }
                return response;
            } catch (IOException ex) {
                response.close();
                throw ex;
            }
        };
    }

    private static void propagarTraza(HttpRequest request) {
        String traceId = MDC.get("traceId");
        if (traceId != null) {
            request.getHeaders().set("X-Trace-Id", traceId);
        }
    }

    public static RestTemplate restTemplate(
            Map<InternalLink, Destination> destinations, int connectTimeout, int readTimeout,
            int getRetries, long retryDelayMs, int circuitFallos,
            long circuitPausaMs) {

        RestTemplate restTemplate = new RestTemplate(
                requestFactory(connectTimeout, readTimeout));

        restTemplate.getInterceptors().add(
                internalHeadersInterceptor(destinations));
        // El circuito observa el resultado final de los reintentos GET
        restTemplate.getInterceptors().add(
                new CircuitBreakerGetInterceptor(circuitFallos, circuitPausaMs));
        restTemplate.getInterceptors().add(
                new ReintentoGetInterceptor(getRetries, retryDelayMs));

        return restTemplate;
    }
}
