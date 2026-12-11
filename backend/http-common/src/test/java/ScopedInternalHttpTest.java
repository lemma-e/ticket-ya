import com.ticketya.http.HttpClientFactory;
import com.ticketya.security.InternalLink;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClientException;
import java.net.InetSocketAddress;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ScopedInternalHttpTest {
    private static final String BASE = "http://localhost:8083";
    private static final String KEY = "synthetic-scoped-key";

    @ParameterizedTest
    @CsvSource({
            "EVENTO_CLIENTE,POST,/clientes/interno/notificaciones/publicacion",
            "EVENTO_LUGAR,GET,/lugares/interno/eventos/evento-1/configuracion",
            "EVENTO_LUGAR,POST,/lugares/interno/eventos/precios-minimos",
            "EVENTO_TICKET,POST,/ticket/interno/eventos/evento-1/bloquear-ventas",
            "EVENTO_TICKET,POST,/ticket/interno/eventos/evento-1/procesar-cancelacion",
            "EVENTO_TICKET,POST,/ticket/interno/eventos/evento-1/notificar-cambio",
            "TICKET_EVENTO,GET,/evento/interno/eventos/evento-1",
            "TICKET_CLIENTE,POST,/clientes/interno/notificaciones/compra",
            "TICKET_CLIENTE,POST,/clientes/interno/notificaciones/cambio",
            "TICKET_CLIENTE,POST,/clientes/interno/notificaciones/cancelacion",
            "TICKET_LUGAR,GET,/lugares/interno/sectores/11/precio",
            "TICKET_LUGAR,GET,/lugares/interno/reportes/eventos/evento-1/sectores",
            "TICKET_LUGAR,POST,/lugares/interno/reservas/validar",
            "TICKET_LUGAR,POST,/lugares/interno/sectores/generales/reservas/validar",
            "TICKET_LUGAR,POST,/lugares/asiento/confirmar",
            "TICKET_LUGAR,POST,/lugares/interno/sectores/generales/confirmar",
            "TICKET_LUGAR,POST,/lugares/interno/asientos/11/liberar-venta",
            "TICKET_LUGAR,POST,/lugares/interno/sectores/generales/11/liberar-venta",
            "TICKET_LUGAR,DELETE,/lugares/reservas/11",
            "TICKET_LUGAR,DELETE,/lugares/sectores/generales/reservas/11"
    })
    void sendsOnlyMatchingCredential(InternalLink link, String method, String path) {
        Map<String, String> origins = Map.of("CLIENTE", "http://localhost:8081", "EVENTO", "http://localhost:8082",
                "LUGAR", "http://localhost:8083", "TICKET", "http://localhost:8084");
        Map<InternalLink, HttpClientFactory.Destination> configured = new EnumMap<>(InternalLink.class);
        String[] direction = link.name().split("_");
        String base = origins.get(direction[1]);
        String key = "synthetic-" + link.name();
        String otherBase = null;
        for (InternalLink candidate : InternalLink.values()) {
            String[] pair = candidate.name().split("_");
            if (direction[0].equals(pair[0])) {
                configured.put(candidate, new HttpClientFactory.Destination(origins.get(pair[1]), "synthetic-" + candidate.name()));
                if (candidate != link) otherBase = origins.get(pair[1]);
            }
        }
        assertNotNull(otherBase);
        var client = HttpClientFactory.restTemplate(configured, 1000, 1000, 0, 0, 3, 10000);
        var server = MockRestServiceServer.bindTo(client).build();
        HttpHeaders headers = new HttpHeaders();
        headers.set(InternalLink.HEADER, "injected-value");
        var entity = new HttpEntity<>(headers);
        server.expect(requestTo(base + path)).andExpect(header(InternalLink.HEADER, key))
                .andRespond(withSuccess("ok", MediaType.TEXT_PLAIN));
        server.expect(requestTo(base + path)).andExpect(request -> assertNull(request.getHeaders().getFirst(InternalLink.HEADER)))
                .andRespond(withSuccess("ok", MediaType.TEXT_PLAIN));
        server.expect(requestTo("http://localhost:8089" + path)).andExpect(request -> assertNull(request.getHeaders().getFirst(InternalLink.HEADER)))
                .andRespond(withSuccess("ok", MediaType.TEXT_PLAIN));
        server.expect(requestTo(otherBase + path)).andExpect(request -> assertNull(request.getHeaders().getFirst(InternalLink.HEADER)))
                .andRespond(withSuccess("ok", MediaType.TEXT_PLAIN));
        client.exchange(base + path, HttpMethod.valueOf(method), entity, String.class);
        client.exchange(base + path, HttpMethod.PATCH, entity, String.class);
        client.exchange("http://localhost:8089" + path, HttpMethod.valueOf(method), entity, String.class);
        client.exchange(otherBase + path, HttpMethod.valueOf(method), entity, String.class);
        server.verify();
    }

    @Test
    void realRedirectDoesNotForwardCredential() throws Exception {
        HttpServer target = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        HttpServer origin = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger followed = new AtomicInteger();
        AtomicInteger initial = new AtomicInteger();
        try {
            target.createContext("/", exchange -> {
                followed.incrementAndGet();
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
            });
            origin.createContext("/evento/interno/eventos/evento-1", exchange -> {
                if (KEY.equals(exchange.getRequestHeaders().getFirst(InternalLink.HEADER))) initial.incrementAndGet();
                exchange.getResponseHeaders().set("Location", "http://127.0.0.1:" + target.getAddress().getPort() + "/");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            });
            target.start(); origin.start();
            String base = "http://127.0.0.1:" + origin.getAddress().getPort();
            var client = HttpClientFactory.restTemplate(Map.of(InternalLink.TICKET_EVENTO,
                    new HttpClientFactory.Destination(base, KEY)), 2000, 2000, 0, 0, 3, 10000);
            assertThrows(RestClientException.class, () -> client.getForObject(base + "/evento/interno/eventos/evento-1", String.class));
            assertEquals(1, initial.get());
            assertEquals(0, followed.get());
        } finally { origin.stop(0); target.stop(0); }
    }

    @Test
    void noCredentialsOnPublicRequestEvenIfCallerSetsHeader() {
        var client = HttpClientFactory.restTemplate(Map.of(InternalLink.TICKET_LUGAR,
                new HttpClientFactory.Destination(BASE, KEY)), 1000, 1000, 0, 0, 3, 10000);
        var server = MockRestServiceServer.bindTo(client).build();
        server.expect(requestTo(BASE + "/lugares")).andExpect(request -> assertNull(request.getHeaders().getFirst(InternalLink.HEADER)))
                .andRespond(withSuccess("ok", MediaType.TEXT_PLAIN));
        HttpHeaders headers = new HttpHeaders(); headers.set(InternalLink.HEADER, KEY);
        client.exchange(BASE + "/lugares", HttpMethod.GET, new HttpEntity<>(headers), String.class);
        server.verify();
    }
}
