import com.microservicioticket.config.AppConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.MDC;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class HttpClientConfigTest {

    private static final String URL =
            "http://localhost:8083/lugares/interno/sectores/11/precio";
    private static final String POST_URL = "http://localhost:8083/lugares/interno/reservas/validar";

    private static final String CLAVE = "clave-interna-prueba";

    @AfterEach
    void limpiarTrazabilidad() {
        MDC.remove("traceId");
    }

    @ParameterizedTest
    @CsvSource({
            "0,5000",
            "2000,0",
            "-1,5000",
            "2000,-1"
    })
    void rechazaTimeoutsInvalidos(
            int conexion, int lectura) {

        assertThrows(IllegalArgumentException.class,
                () -> new AppConfig().restTemplate(
                        "", "", CLAVE, "http://localhost:8082", "http://localhost:8081", "http://localhost:8083", conexion, lectura,
                        1, 0, 3, 10000));
    }

    @Test
    void getReintentaYConservaCabeceras() {
        MDC.put("traceId", "trace-prueba");

        RestTemplate cliente = new AppConfig().restTemplate(
                "", "", CLAVE, "http://localhost:8082", "http://localhost:8081", "http://localhost:8083", 2000, 5000,
                1, 0, 1, 10000);

        MockRestServiceServer servidor =
                MockRestServiceServer.bindTo(cliente).build();

        servidor.expect(requestTo(URL))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-TicketYa-Internal", CLAVE))
                .andExpect(header("X-Trace-Id", "trace-prueba"))
                .andRespond(withStatus(
                        HttpStatus.SERVICE_UNAVAILABLE));

        servidor.expect(requestTo(URL))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-TicketYa-Internal", CLAVE))
                .andExpect(header("X-Trace-Id", "trace-prueba"))
                .andRespond(withSuccess(
                        "ok", MediaType.TEXT_PLAIN));

        servidor.expect(requestTo(URL))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        "ok", MediaType.TEXT_PLAIN));

        assertEquals("ok",
                cliente.getForObject(URL, String.class));

        assertEquals("ok",
                cliente.getForObject(URL, String.class));

        servidor.verify();
    }

    @Test
    void circuitoAbiertoNoBloqueaNiReintentaPost() {
        MDC.remove("traceId");

        RestTemplate cliente = new AppConfig().restTemplate(
                "", "", CLAVE, "http://localhost:8082", "http://localhost:8081", "http://localhost:8083", 2000, 5000,
                1, 0, 1, 10000);

        MockRestServiceServer servidor =
                MockRestServiceServer.bindTo(cliente).build();

        servidor.expect(requestTo(URL))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(
                        HttpStatus.SERVICE_UNAVAILABLE));

        servidor.expect(requestTo(URL))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(
                        HttpStatus.SERVICE_UNAVAILABLE));

        servidor.expect(requestTo(POST_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-TicketYa-Internal", CLAVE))
                .andExpect(request -> assertNull(
                        request.getHeaders().getFirst("X-Trace-Id")))
                .andRespond(withStatus(
                        HttpStatus.SERVICE_UNAVAILABLE));

        assertThrows(HttpServerErrorException.class,
                () -> cliente.getForObject(URL, String.class));

        HttpServerErrorException fallback = assertThrows(
                HttpServerErrorException.class,
                () -> cliente.getForObject(URL, String.class));

        assertEquals("circuit-open",
                fallback.getResponseHeaders()
                        .getFirst("X-TicketYa-Fallback"));

        assertThrows(HttpServerErrorException.class,
                () -> cliente.postForObject(
                        POST_URL, "compra", String.class));

        servidor.verify();
    }
}