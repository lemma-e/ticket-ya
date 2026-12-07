import com.microserviciocliente.client.ApiService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class ApiServiceTimeoutTest {

    @ParameterizedTest
    @ValueSource(strings = {"evento", "lugar"})
    void cortaConsultaCuandoServicioTardaDemasiado(
            String servicio) throws Exception {

        HttpServer servidor = crearServidor(
                ruta(servicio), 1500, "[]", new AtomicReference<>());

        try {
            contexto(url(servidor))
                    .withPropertyValues(
                            "ticketya.http.connect-timeout-ms=1000",
                            "ticketya.http.read-timeout-ms=200"
                    )
                    .run(contexto -> {
                        assertNull(contexto.getStartupFailure());

                        ApiService api =
                                contexto.getBean(ApiService.class);

                        ResourceAccessException error = assertThrows(
                                ResourceAccessException.class,
                                () -> {
                                    if ("evento".equals(servicio)) {
                                        api.buscarEventos();
                                    } else {
                                        api.listarLugares();
                                    }
                                });

                        assertInstanceOf(
                                SocketTimeoutException.class,
                                error.getMostSpecificCause());
                    });
        } finally {
            servidor.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"evento", "lugar"})
    void permiteRespuestaValidaYConservaTraceId(
            String servicio) throws Exception {

        AtomicReference<String> traceRecibido =
                new AtomicReference<>();

        String json = "evento".equals(servicio)
                ? "[{\"id\":\"evento-1\"}]"
                : "[{\"id\":42}]";

        HttpServer servidor = crearServidor(
                ruta(servicio), 0, json, traceRecibido);

        try (MDC.MDCCloseable ignored =
                     MDC.putCloseable("traceId", "trace-prueba")) {

            contexto(url(servidor)).run(contexto -> {
                assertNull(contexto.getStartupFailure());

                ApiService api =
                        contexto.getBean(ApiService.class);

                if ("evento".equals(servicio)) {
                    var eventos = api.buscarEventos();
                    assertEquals(1, eventos.size());
                    assertEquals("evento-1", eventos.get(0).getId());
                } else {
                    var lugares = api.listarLugares();
                    assertEquals(1, lugares.size());
                    assertEquals(42L, lugares.get(0).getId());
                }

                assertEquals("trace-prueba", traceRecibido.get());
            });
        } finally {
            servidor.stop(0);
        }
    }

    @ParameterizedTest
    @CsvSource({
            "0,5000",
            "-1,5000",
            "2000,0",
            "2000,-1"
    })
    void rechazaTimeoutsInvalidos(
            int connectTimeout, int readTimeout) {

        contexto("http://127.0.0.1:1")
                .withPropertyValues(
                        "ticketya.http.connect-timeout-ms=" + connectTimeout,
                        "ticketya.http.read-timeout-ms=" + readTimeout
                )
                .run(contexto -> {
                    Throwable error = contexto.getStartupFailure();
                    assertNotNull(error);

                    Throwable causa =
                            NestedExceptionUtils.getMostSpecificCause(error);

                    assertInstanceOf(IllegalArgumentException.class, causa);

                    assertEquals(
                            "Los timeouts HTTP deben ser mayores que cero",
                            causa.getMessage());
                });
    }

    private ApplicationContextRunner contexto(String url) {
        return new ApplicationContextRunner()
                .withBean(RestClient.Builder.class, RestClient::builder)
                .withUserConfiguration(ApiService.class)
                .withPropertyValues(
                        "microservices.eventos.url=" + url,
                        "microservices.lugar.url=" + url
                );
    }

    private String ruta(String servicio) {
        return "evento".equals(servicio)
                ? "/evento/buscar"
                : "/lugares";
    }

    private String url(HttpServer servidor) {
        return "http://127.0.0.1:"
                + servidor.getAddress().getPort();
    }

    private HttpServer crearServidor(
            String ruta, long demora, String json,
            AtomicReference<String> traceRecibido) throws IOException {

        HttpServer servidor = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);

        servidor.createContext(ruta, intercambio -> {
            try {
                traceRecibido.set(intercambio.getRequestHeaders()
                        .getFirst("X-Trace-Id"));

                Thread.sleep(demora);

                byte[] respuesta =
                        json.getBytes(StandardCharsets.UTF_8);

                intercambio.getResponseHeaders()
                        .set("Content-Type", "application/json");

                intercambio.sendResponseHeaders(200, respuesta.length);
                intercambio.getResponseBody().write(respuesta);

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException ignored) {
                // El cliente puede cerrar la conexion por timeout
            } finally {
                intercambio.close();
            }
        });

        servidor.start();
        return servidor;
    }
}