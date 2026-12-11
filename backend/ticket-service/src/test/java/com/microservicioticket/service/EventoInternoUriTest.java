package com.microservicioticket.service;

import com.microservicioticket.config.AppConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;

import java.net.URI;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class EventoInternoUriTest {
    private static final String BASE = "http://localhost:8082";
    private static final String CLAVE = "fixture-interna-s03-02";

    @Test
    void clienteConfiguradoConsultaInternoConClaveYSinJwt() {
        var rest = new AppConfig().restTemplate(CLAVE, "", "", BASE, "http://localhost:8081", "http://localhost:8083", 2000, 5000, 0, 0, 3, 10000);
        var servidor = MockRestServiceServer.bindTo(rest).build();

        servidor.expect(requestTo(BASE + "/evento/interno/eventos/evento-1"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-TicketYa-Internal", CLAVE))
                .andExpect(request -> assertNull(request.getHeaders().getFirst("Authorization")))
                .andRespond(withSuccess("{\"id\":\"evento-1\",\"estado\":\"CANCELADO\"}",
                        MediaType.APPLICATION_JSON));

        Map<?, ?> evento = rest.getForObject(EventoInternoUri.detalle(BASE, "evento-1"), Map.class);
        assertNotNull(evento);
        assertEquals("CANCELADO", evento.get("estado"));
        servidor.verify();
    }

    @Test
    void identificadorEsUnSoloSegmentoSinCambiarHostQueryOFragmento() {
        URI uri = EventoInternoUri.detalle(BASE, "evento/otro?x=1#fragmento");

        assertEquals("localhost", uri.getHost());
        assertEquals(8082, uri.getPort());
        assertEquals("/evento/interno/eventos/evento%2Fotro%3Fx%3D1%23fragmento", uri.getRawPath());
        assertNull(uri.getRawQuery());
        assertNull(uri.getRawFragment());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", ".", ".."})
    void rechazaIdentificadoresVaciosODotSegments(String id) {
        assertThrows(IllegalArgumentException.class, () -> EventoInternoUri.detalle(BASE, id));
    }
}
