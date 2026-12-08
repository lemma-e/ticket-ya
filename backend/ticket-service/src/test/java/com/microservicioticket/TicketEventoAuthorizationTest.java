package com.microservicioticket;

import com.microservicioticket.Repository.CompraRepository;
import com.microservicioticket.Repository.TicketRepository;
import com.microservicioticket.config.SecurityConfig;
import com.microservicioticket.controller.TicketController;
import com.microservicioticket.entity.TicketEntity;
import com.microservicioticket.service.PagoMockService;
import com.microservicioticket.service.PermisosTicketService;
import com.microservicioticket.service.TicketService;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import org.yaml.snakeyaml.Yaml;

import java.io.Reader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(TicketController.class)
@Import({SecurityConfig.class, TicketService.class, PermisosTicketService.class})
@TestPropertySource(properties = {
        "ticketya.jwt.secret=" + TicketEventoAuthorizationTest.SECRET,
        "ticketya.internal.key=fixture-interna-s03-02-historial"
})
class TicketEventoAuthorizationTest {
    static final String SECRET = "ticketya-fixture-s03-02-historial-jwt-no-produccion";
    private static final String RUTA = "/ticket/{id}/evento";
    private static final long TICKET = 101L;
    private static final String EVENTO = "evento-sintetico";
    private static final String CLIENTE = "cliente-propietario";
    private static final String NOMBRE = "Evento de prueba";
    private static final String FECHA = "2030-01-01T20:00:00";

    @Autowired private MockMvc mvc;
    @MockitoBean private TicketRepository tickets;
    @MockitoBean private CompraRepository compras;
    @MockitoBean private PagoMockService pagos;
    @MockitoBean private RestTemplate restTemplate;

    @ParameterizedTest
    @ValueSource(strings = {"PUBLICADO", "AGOTADO", "SUSPENDIDO", "CANCELADO", "FINALIZADO"})
    void titularConservaResumenDeEvento(String estado) throws Exception {
        simularTicket(ticket());
        simularEvento(evento(estado));

        verificarResumen(consultar(CLIENTE, "CLIENTE"), estado);
        soloLecturas();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void conservaHistorialDeEntradaDevueltaIncluidaLaLegada(boolean legada) throws Exception {
        TicketEntity ticket = ticket();
        ticket.setEstadoDevolucion("DEVUELTA");
        if (legada) ticket.setIdCompra(null);
        simularTicket(ticket);
        simularEvento(evento("CANCELADO"));

        verificarResumen(consultar(CLIENTE, "CLIENTE"), "CANCELADO");
        soloLecturas();
    }

    @ParameterizedTest
    @ValueSource(strings = {"BORRADOR", "CANCELADO"})
    void administradorPuedeConsultarCualquierTicket(String estado) throws Exception {
        simularTicket(ticket());
        simularEvento(evento(estado));

        verificarResumen(consultar("admin-1", "ADMINISTRADOR"), estado);
        soloLecturas();
    }

    @Test
    void niElTitularPuedeVerBorradorMedianteUnTicketInconsistente() throws Exception {
        simularTicket(ticket());
        simularEvento(evento("BORRADOR"));

        consultar(CLIENTE, "CLIENTE").andExpect(status().isNotFound())
                .andExpect(content().string(""));
        soloLecturas();
    }

    @Test
    void titularNoPuedeCambiarEventoNiPropietarioPorParametrosOCabecera() throws Exception {
        simularTicket(ticket());

        mvc.perform(get(RUTA, TICKET)
                        .param("idCliente", CLIENTE)
                        .param("idEvento", EVENTO)
                        .header("X-User-Id", CLIENTE)
                        .header("Authorization", "Bearer " + token("cliente-ajeno", "CLIENTE")))
                .andExpect(status().isNotFound())
                .andExpect(content().string(""));

        soloLecturaTicket();
        verifyNoInteractions(restTemplate);
    }

    @Test
    void seUsaElEventoPersistidoAunqueElTitularEnvieOtroIdentificador() throws Exception {
        simularTicket(ticket());
        simularEvento(evento("FINALIZADO"));

        verificarResumen(mvc.perform(get(RUTA, TICKET)
                .param("idEvento", "evento-distinto")
                .param("idCliente", "cliente-distinto")
                .header("Authorization", "Bearer " + token(CLIENTE, "CLIENTE"))), "FINALIZADO");
        soloLecturas();
    }

    @Test
    void ticketInexistenteTieneMismo404QueAjeno() throws Exception {
        when(tickets.findById(TICKET)).thenReturn(Optional.empty());

        consultar(CLIENTE, "CLIENTE").andExpect(status().isNotFound())
                .andExpect(content().string(""));

        soloLecturaTicket();
        verifyNoInteractions(restTemplate);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ORGANIZADOR", "PERSONAL_ACCESO"})
    void rolInsuficienteNoConsultaTicketAunqueCoincidaSubject(String rol) throws Exception {
        consultar(CLIENTE, rol).andExpect(status().isForbidden());
        sinLecturas();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"fixture-interna-s03-02-historial"})
    void claveInternaNoReemplazaJwtEnRutaExterna(String clave) throws Exception {
        MockHttpServletRequestBuilder request = get(RUTA, TICKET);
        if (clave != null) request.header("X-TicketYa-Internal", clave);

        mvc.perform(request).andExpect(status().isUnauthorized());
        sinLecturas();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void jwtVencidoOFirmaIncorrectaNoPermiteConsultar(boolean vencido) throws Exception {
        String jwt = token(CLIENTE, "CLIENTE", vencido ? SECRET : SECRET + "-otra",
                vencido ? Instant.now().minusSeconds(600) : Instant.now().plusSeconds(600));
        mvc.perform(get(RUTA, TICKET).header("Authorization", "Bearer " + jwt))
                .andExpect(status().isUnauthorized());
        sinLecturas();
    }

    @Test
    void idDeTicketNoNumericoNoConsultaRepositorios() throws Exception {
        mvc.perform(get(RUTA, "no-numerico")
                        .header("Authorization", "Bearer " + token(CLIENTE, "CLIENTE")))
                .andExpect(status().isBadRequest());
        sinLecturas();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {".."})
    void referenciaPersistidaInvalidaNoConsultaOtroServicio(String referencia) throws Exception {
        TicketEntity ticket = ticket();
        ticket.setIdEvento(referencia);
        simularTicket(ticket);

        consultar(CLIENTE, "CLIENTE").andExpect(status().isNotFound())
                .andExpect(content().string(""));
        soloLecturaTicket();
        verifyNoInteractions(restTemplate);
    }

    @Test
    void eventoInexistenteNoExponeDetallesDelServicioRemoto() throws Exception {
        simularTicket(ticket());
        when(restTemplate.getForObject(any(URI.class), eq(Map.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND,
                        "No encontrado", HttpHeaders.EMPTY, "detalle interno".getBytes(StandardCharsets.UTF_8),
                        StandardCharsets.UTF_8));

        consultar(CLIENTE, "CLIENTE").andExpect(status().isNotFound())
                .andExpect(content().string(""));
        soloLecturas();
    }

    @Test
    void eventoCaidoDevuelve503SinExponerError() throws Exception {
        simularTicket(ticket());
        when(restTemplate.getForObject(any(URI.class), eq(Map.class)))
                .thenThrow(new ResourceAccessException("detalle interno sintetico"));

        consultar(CLIENTE, "CLIENTE").andExpect(status().isServiceUnavailable())
                .andExpect(content().string(""));
        soloLecturas();
    }

    @Test
    void errorRemotoDevuelve502SinExponerError() throws Exception {
        simularTicket(ticket());
        when(restTemplate.getForObject(any(URI.class), eq(Map.class)))
                .thenThrow(HttpServerErrorException.create(HttpStatus.INTERNAL_SERVER_ERROR,
                        "Fallo", HttpHeaders.EMPTY, "detalle interno".getBytes(StandardCharsets.UTF_8),
                        StandardCharsets.UTF_8));

        consultar(CLIENTE, "CLIENTE").andExpect(status().isBadGateway())
                .andExpect(content().string(""));
        soloLecturas();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ID_DISTINTO", "NOMBRE_AUSENTE", "FECHA_INVALIDA",
            "ESTADO_DESCONOCIDO", "ESTADO_AUSENTE", "RESPUESTA_NULA"})
    void respuestaInvalidaNoSeDevuelveAlCliente(String defecto) throws Exception {
        simularTicket(ticket());
        Map<String, Object> evento = new HashMap<>(evento("CANCELADO"));
        switch (defecto) {
            case "ID_DISTINTO" -> evento.put("id", "otro-evento");
            case "NOMBRE_AUSENTE" -> evento.remove("nombre");
            case "FECHA_INVALIDA" -> evento.put("fechaHora", "fecha-invalida");
            case "ESTADO_DESCONOCIDO" -> evento.put("estado", "DESCONOCIDO");
            case "ESTADO_AUSENTE" -> evento.remove("estado");
            default -> { }
        }
        simularEvento("RESPUESTA_NULA".equals(defecto) ? null : evento);

        consultar(CLIENTE, "CLIENTE").andExpect(status().isBadGateway())
                .andExpect(content().string(""));
        soloLecturas();
    }

    @Test
    void contratoOpenApiDocumentaTitularidadYProyeccion() throws Exception {
        Path archivo = null;
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path candidato = dir.resolve("docs/openapi/ticket-api.yaml");
            if (Files.isRegularFile(candidato)) {
                archivo = candidato;
                break;
            }
        }
        assertNotNull(archivo);
        Map<?, ?> contrato;
        try (Reader reader = Files.newBufferedReader(archivo)) {
            contrato = new Yaml().load(reader);
        }
        Map<?, ?> paths = (Map<?, ?>) contrato.get("paths");
        Map<?, ?> ruta = (Map<?, ?>) paths.get("/ticket/{id}/evento");
        Map<?, ?> get = (Map<?, ?>) ruta.get("get");
        assertEquals(List.of(Map.of("bearerAuth", List.of())), get.get("security"));
        assertTrue(((Map<?, ?>) get.get("responses")).keySet()
                .containsAll(List.of("200", "400", "401", "403", "404", "502", "503")));
        Map<?, ?> componentes = (Map<?, ?>) contrato.get("components");
        Map<?, ?> esquema = (Map<?, ?>) ((Map<?, ?>) componentes.get("schemas")).get("TicketEvento");
        assertEquals(Set.of("id", "nombre", "fechaHora", "estado"),
                ((Map<?, ?>) esquema.get("properties")).keySet());
        assertEquals(Boolean.FALSE, esquema.get("additionalProperties"));
    }

    private void verificarResumen(ResultActions respuesta, String estado) throws Exception {
        respuesta.andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(EVENTO))
                .andExpect(jsonPath("$.nombre").value(NOMBRE))
                .andExpect(jsonPath("$.fechaHora").value(FECHA))
                .andExpect(jsonPath("$.estado").value(estado))
                .andExpect(jsonPath("$.*", hasSize(4)))
                .andExpect(jsonPath("$.organizador").doesNotExist())
                .andExpect(jsonPath("$.demanda").doesNotExist());
    }

    private TicketEntity ticket() {
        TicketEntity ticket = new TicketEntity();
        ticket.setId(TICKET);
        ticket.setIdCompra(201L);
        ticket.setIdCliente(CLIENTE);
        ticket.setIdEvento(EVENTO);
        return ticket;
    }

    private Map<String, Object> evento(String estado) {
        return Map.of("id", EVENTO, "nombre", NOMBRE, "fechaHora", FECHA, "estado", estado,
                "organizador", "organizador-1", "demanda", "ALTA");
    }

    private void simularTicket(TicketEntity ticket) {
        when(tickets.findById(TICKET)).thenReturn(Optional.of(ticket));
    }

    private void simularEvento(Map<String, Object> evento) {
        when(restTemplate.getForObject(argThat((URI uri) ->
                uri != null && uri.getPath().equals("/evento/interno/eventos/" + EVENTO)),
                eq(Map.class))).thenReturn(evento);
    }

    private void soloLecturaTicket() {
        verify(tickets).findById(TICKET);
        verifyNoMoreInteractions(tickets);
        verifyNoInteractions(compras, pagos);
    }

    private void soloLecturas() {
        soloLecturaTicket();
        verify(restTemplate).getForObject(argThat((URI uri) ->
                uri != null && uri.getPath().equals("/evento/interno/eventos/" + EVENTO)),
                eq(Map.class));
        verifyNoMoreInteractions(restTemplate);
    }

    private void sinLecturas() {
        verifyNoInteractions(tickets, compras, pagos, restTemplate);
    }

    private ResultActions consultar(String usuario, String rol) throws Exception {
        return mvc.perform(get(RUTA, TICKET).header("Authorization", "Bearer " + token(usuario, rol)));
    }

    private String token(String usuario, String rol) throws Exception {
        return token(usuario, rol, SECRET, Instant.now().plusSeconds(600));
    }

    private String token(String usuario, String rol, String clave, Instant expira) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer("ticketya")
                .subject(usuario)
                .claim("roles", List.of(rol))
                .issueTime(Date.from(Instant.now().minusSeconds(1200)))
                .expirationTime(Date.from(expira))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        jwt.sign(new MACSigner(clave.getBytes(StandardCharsets.UTF_8)));
        return jwt.serialize();
    }
}
