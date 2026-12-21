import com.ticketya.security.JwtTestKeys;
import com.ticketya.gateway.GatewayServiceApplication;
import com.sun.net.httpserver.HttpServer;
import com.nimbusds.jwt.JWTClaimsSet;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(
        classes = GatewayServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@AutoConfigureWebTestClient
class GatewayRoutingTest {

    static final JwtTestKeys.KeyMaterial KEYS = JwtTestKeys.current();

    // Cada prueba S03-12 identifica su solicitud en el stub sin depender del orden de ejecucion.
    private static final Set<String> SOLICITUDES_S03_12 = ConcurrentHashMap.newKeySet();

    private static final HttpServer CLIENTE = iniciar("cliente");
    private static final HttpServer EVENTO = iniciar("evento");
    private static final HttpServer LUGAR = iniciar("lugar");
    private static final HttpServer TICKET = iniciar("ticket");

    @Autowired
    private WebTestClient webClient;

    @DynamicPropertySource
    static void configurarUrls(DynamicPropertyRegistry registry) {
        JwtTestKeys.publicProperty(registry);
        registry.add("TICKETYA_CLIENTE_URL", () -> url(CLIENTE));
        registry.add("TICKETYA_EVENTO_URL", () -> url(EVENTO));
        registry.add("TICKETYA_LUGAR_URL", () -> url(LUGAR));
        registry.add("TICKETYA_TICKET_URL", () -> url(TICKET));
    }

    @ParameterizedTest
    @CsvSource({
            "GET, /evento/buscar?ciudad=Tandil, evento",
            "GET, /lugares/buscarPorCiudad?ciudad=Tandil, lugar",
            "POST, /clientes/login, cliente"
    })
    void enrutaPeticionesPublicas(
            String metodo, String ruta, String servicio) {

        webClient.method(HttpMethod.valueOf(metodo))
                .uri(ruta)
                .exchange()
                .expectStatus().isOk()
                .expectHeader()
                .valueEquals("X-TicketYa-Gateway", "TicketYa")
                .expectBody(String.class)
                .isEqualTo(servicio + "|" + metodo + "|" + ruta);
    }

    @Test
    void enrutaTicketConJwtValido() throws Exception {
        webClient.get()
                .uri("/ticket/clientes/cliente-prueba")
                .headers(h -> {
                    try {
                        h.setBearerAuth(token());
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                })
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo(
                        "ticket|GET|/ticket/clientes/cliente-prueba");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/ticket/clientes/cliente-prueba",
            "/clientes/cliente-prueba",
            "/evento/admin/todos",
            "/evento/organizador/cliente-prueba"
    })
    void protegeRutasPrivadasSinJwt(String ruta) {
        webClient.get()
                .uri(ruta)
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/clientes/interno",
            "/clientes/interno/prueba",
            "/evento/interno",
            "/evento/interno/prueba",
            "/lugares/interno",
            "/lugares/interno/prueba",
            "/ticket/interno",
            "/ticket/interno/prueba"
    })
    void bloqueaRutasInternasInclusoConJwt(String ruta)
            throws Exception {

        String jwt = token();

        webClient.get()
                .uri(ruta)
                .headers(h -> h.setBearerAuth(jwt))
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void endpointInternoEventoNoEsPublicoAunqueSeEnvieClaveInterna() {
        webClient.get()
                .uri("/evento/interno/eventos/evento-1")
                .header("X-TicketYa-Internal", "fixture-interna-s03-02")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void endpointInternoEventoBloqueadoParaAdministradorConClaveInterna() throws Exception {
        String jwt = token("ADMINISTRADOR");
        webClient.get()
                .uri("/evento/interno/eventos/evento-1")
                .headers(h -> h.setBearerAuth(jwt))
                .header("X-TicketYa-Internal", "fixture-interna-s03-02")
                .exchange()
                .expectStatus().isForbidden();
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLIENTE", "ORGANIZADOR", "ADMINISTRADOR"})
    void s03_12BloqueaConfirmacionInternaParaCualquierRol(String rol) throws Exception {
        verificarConfirmacionBloqueada(token(rol), false, 403);
    }

    @Test
    void s03_12BloqueaConfirmacionConJwtYClaveInternaFalsificada() throws Exception {
        verificarConfirmacionBloqueada(token("ADMINISTRADOR"), true, 403);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void s03_12BloqueaConfirmacionSinJwt(boolean cabeceraInterna) {
        verificarConfirmacionBloqueada(null, cabeceraInterna, 401);
    }

    private void verificarConfirmacionBloqueada(
            String jwt, boolean cabeceraInterna, int esperado) {
        String trace = "s03-12-" + UUID.randomUUID();
        var solicitud = webClient.post()
                .uri("/lugares/asiento/confirmar")
                .header("X-Trace-Id", trace)
                .contentType(MediaType.APPLICATION_JSON);
        if (jwt != null) {
            solicitud.headers(h -> h.setBearerAuth(jwt));
        }
        if (cabeceraInterna) {
            solicitud.header("X-TicketYa-Internal", "fixture-interna-s03-12");
        }

        var resultado = solicitud
                .bodyValue(Map.of("idAsiento", 1L, "idCliente", "cliente-prueba", "idTicket", 2L))
                .exchange()
                .expectBody()
                .returnResult();

        assertAll("S03-12: la confirmacion se deniega en Gateway",
                () -> assertEquals(esperado, resultado.getStatus().value(), "Estado HTTP"),
                () -> assertFalse(SOLICITUDES_S03_12.contains(trace),
                        "La solicitud de confirmacion llego al servicio de destino"));
    }

    @Test
    void s03_12ConservaEnrutamientoDeReservaLegitima() throws Exception {
        String trace = "s03-12-" + UUID.randomUUID();
        String jwt = token("CLIENTE");

        webClient.post()
                .uri("/lugares/reservar")
                .header("X-Trace-Id", trace)
                .headers(h -> h.setBearerAuth(jwt))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("idAsiento", 1L, "idCliente", "cliente-prueba"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("lugar|POST|/lugares/reservar");

        assertTrue(SOLICITUDES_S03_12.contains(trace), "La reserva debe llegar a Lugar");
    }

    @Test
    void s03_12ConservaEnrutamientoDeConsultaPublica() {
        String trace = "s03-12-" + UUID.randomUUID();

        webClient.get()
                .uri("/lugares/buscarPorCiudad?ciudad=Tandil")
                .header("X-Trace-Id", trace)
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .isEqualTo("lugar|GET|/lugares/buscarPorCiudad?ciudad=Tandil");

        assertTrue(SOLICITUDES_S03_12.contains(trace), "La consulta debe llegar a Lugar");
    }

    @Test
    void eliminaCabecerasFalsificadasYPropagaTraceId() {
        webClient.get()
                .uri("/evento")
                .header("X-TicketYa-Internal", "falso")
                .header("X-User-Id", "otro-cliente")
                .header("X-User-Roles", "ADMINISTRADOR")
                .header("X-Trace-Id", "trace-prueba-123")
                .exchange()
                .expectStatus().isOk()
                .expectHeader()
                .valueEquals("X-Test-Internal", "ausente")
                .expectHeader()
                .valueEquals("X-Test-User-Id", "ausente")
                .expectHeader()
                .valueEquals("X-Test-User-Roles", "ausente")
                .expectHeader()
                .valueEquals("X-Test-Trace", "trace-prueba-123")
                .expectHeader()
                .valueEquals("X-Trace-Id", "trace-prueba-123");
    }

    @Test
    void reemplazaTraceIdInvalido() {
        webClient.get()
                .uri("/evento")
                .header("X-Trace-Id", "x")
                .exchange()
                .expectStatus().isOk()
                .expectHeader()
                .valueMatches("X-Trace-Id", "[0-9a-f-]{36}");
    }

    @Test
    void rechazaJwtInvalido() {
        webClient.get()
                .uri("/ticket/clientes/cliente-prueba")
                .headers(h -> h.setBearerAuth("token-invalido"))
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void permiteConsultarSalud() {
        webClient.get()
                .uri("/actuator/health")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("UP");
    }

    @Test
    void rechazaJwtFirmadoSinAudienciaAntesDeEnrutar() throws Exception {
        Instant now = Instant.now();
        String jwt = KEYS.sign(new JWTClaimsSet.Builder().issuer("ticketya")
                .subject("cliente-prueba").claim("roles", "CLIENTE")
                .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(120))).build());

        webClient.get().uri("/ticket/clientes/cliente-prueba")
                .headers(h -> h.setBearerAuth(jwt))
                .exchange()
                .expectStatus().isUnauthorized();
    }

    private static String token() throws Exception {
        return token("CLIENTE");
    }

    private static String token(String rol) throws Exception {
        Instant ahora = Instant.now();

        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer("ticketya").audience("ticketya-api")
                .subject("cliente-prueba")
                .claim("roles", rol)
                .issueTime(Date.from(ahora))
                .expirationTime(Date.from(ahora.plusSeconds(120)))
                .build();

        return KEYS.sign(claims);
    }

    private static HttpServer iniciar(String servicio) {
        try {
            HttpServer servidor = HttpServer.create(
                    new InetSocketAddress("127.0.0.1", 0), 0);

            servidor.createContext("/", intercambio -> {
                try {
                    var entrada = intercambio.getRequestHeaders();
                    var salida = intercambio.getResponseHeaders();

                    String trace = entrada.getFirst("X-Trace-Id");
                    if (trace != null && trace.startsWith("s03-12-")) {
                        SOLICITUDES_S03_12.add(trace);
                    }

                    salida.set("X-Test-Internal",
                            valor(entrada.getFirst("X-TicketYa-Internal")));

                    salida.set("X-Test-User-Id",
                            valor(entrada.getFirst("X-User-Id")));

                    salida.set("X-Test-User-Roles",
                            valor(entrada.getFirst("X-User-Roles")));

                    salida.set("X-Test-Trace",
                            valor(entrada.getFirst("X-Trace-Id")));

                    salida.set("Content-Type", "text/plain");

                    byte[] respuesta = (
                            servicio + "|"
                                    + intercambio.getRequestMethod() + "|"
                                    + intercambio.getRequestURI()
                    ).getBytes(StandardCharsets.UTF_8);

                    intercambio.sendResponseHeaders(
                            200, respuesta.length);

                    intercambio.getResponseBody().write(respuesta);
                } finally {
                    intercambio.close();
                }
            });

            servidor.start();
            return servidor;

        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String valor(String valor) {
        return valor == null ? "ausente" : valor;
    }

    private static String url(HttpServer servidor) {
        return "http://127.0.0.1:"
                + servidor.getAddress().getPort();
    }

    @AfterAll
    static void cerrarServidores() {
        CLIENTE.stop(0);
        EVENTO.stop(0);
        LUGAR.stop(0);
        TICKET.stop(0);
    }
}