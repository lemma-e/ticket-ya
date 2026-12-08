package com.microservicioticket;

import com.microservicioticket.Repository.CompraRepository;
import com.microservicioticket.Repository.TicketRepository;
import com.microservicioticket.config.SecurityConfig;
import com.microservicioticket.controller.CancelacionEventoController;
import com.microservicioticket.entity.TicketEntity;
import com.microservicioticket.service.AvisoCancelacionService;
import com.microservicioticket.service.BloqueoVentaEventoService;
import com.microservicioticket.service.CancelacionEventoService;
import com.microservicioticket.service.CompraService;
import com.microservicioticket.service.EntregaAvisoService;
import com.microservicioticket.service.TicketService;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(CancelacionEventoController.class)
@Import({SecurityConfig.class, CancelacionEventoService.class})
@TestPropertySource(properties = {
        "ticketya.jwt.secret=" + CancelacionEventoAuthorizationTest.SECRET,
        "ticketya.internal.key=fixture-interna-s03-01"
})
class CancelacionEventoAuthorizationTest {

    // Claves exclusivamente sinteticas; nunca leer credenciales del entorno.
    static final String SECRET = "ticketya-fixture-s03-01-jwt-hs256-no-produccion";
    private static final String RUTA = "/ticket/eventos/{idEvento}/estado-cancelacion";
    private static final String EVENTO = "evento-sintetico-1";
    private static final String DUENO = "organizador-1";
    private static final String AJENO = "organizador-2";

    @Autowired private MockMvc mvc;
    @MockitoBean private TicketRepository ticketRepository;
    @MockitoBean private CompraRepository compraRepository;
    @MockitoBean private TicketService ticketService;
    @MockitoBean private AvisoCancelacionService avisoCancelacionService;
    @MockitoBean private EntregaAvisoService entregaAvisoService;
    @MockitoBean private CompraService compraService;
    @MockitoBean private BloqueoVentaEventoService bloqueoVentaEventoService;
    @MockitoBean private RestTemplate restTemplate;

    @Test
    void organizadorPropietarioPuedeConsultarResumen() throws Exception {
        simularEvento(Map.of("id", EVENTO, "organizador", DUENO, "estado", "CANCELADO"));
        simularResumen();

        consultar(DUENO, "ORGANIZADOR")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idEvento").value(EVENTO))
                .andExpect(jsonPath("$.totalTickets").value(1))
                .andExpect(jsonPath("$.detallePendientes[0].idTicket").value(101));

        InOrder orden = inOrder(restTemplate, ticketRepository);
        orden.verify(restTemplate).getForObject(argThat((URI uri) ->
                uri.getPath().equals("/evento/interno/eventos/" + EVENTO)), eq(Map.class));
        orden.verify(ticketRepository).findByIdEventoOrderByIdAsc(EVENTO);
        sinMutaciones();
    }

    @Test
    void administradorConservaAccesoAlResumen() throws Exception {
        simularResumen();

        consultar("admin-1", "ADMINISTRADOR")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalTickets").value(1));

        verify(ticketRepository).findByIdEventoOrderByIdAsc(EVENTO);
        verifyNoInteractions(restTemplate);
        sinMutaciones();
    }

    @Test
    void organizadorAjenoNoPuedeLeerIdentificadoresNiReintegros() throws Exception {
        simularEvento(Map.of("id", EVENTO, "organizador", DUENO, "estado", "CANCELADO"));
        simularResumen();

        mvc.perform(get(RUTA, EVENTO)
                        .param("idOrganizador", DUENO)
                        .header("Authorization", "Bearer " + token(AJENO, "ORGANIZADOR")))
                .andExpect(status().isForbidden())
                .andExpect(content().string(not(containsString("detallePendientes"))));

        sinLecturasNiMutaciones();
    }

    @Test
    void eventoInexistenteNoRevelaDatos() throws Exception {
        when(restTemplate.getForObject(any(URI.class), eq(Map.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND,
                        "Evento inexistente", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8));
        simularResumen();

        consultar(DUENO, "ORGANIZADOR")
                .andExpect(status().isNotFound())
                .andExpect(content().string(""));

        sinLecturasNiMutaciones();
    }

    @Test
    void eventoNoDisponibleDeniegaConsultaSinLeerTickets() throws Exception {
        when(restTemplate.getForObject(any(URI.class), eq(Map.class)))
                .thenThrow(new ResourceAccessException("Fallo sintetico de conexion"));
        simularResumen();

        consultar(DUENO, "ORGANIZADOR")
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().string(""));

        sinLecturasNiMutaciones();
    }

    @Test
    void respuestaInvalidaSinPropietarioDeniegaConsulta() throws Exception {
        simularEvento(Map.of("id", EVENTO, "estado", "CANCELADO"));
        simularResumen();

        consultar(DUENO, "ORGANIZADOR")
                .andExpect(status().isBadGateway())
                .andExpect(content().string(""));

        sinLecturasNiMutaciones();
    }

    @Test
    void respuestaDeOtroEventoNoAutorizaAunqueCoincidaPropietario() throws Exception {
        simularEvento(Map.of("id", "evento-distinto", "organizador", DUENO,
                "estado", "CANCELADO"));
        simularResumen();

        consultar(DUENO, "ORGANIZADOR")
                .andExpect(status().isBadGateway())
                .andExpect(content().string(""));

        sinLecturasNiMutaciones();
    }

    @Test
    void errorDelServicioEventoDeniegaConsulta() throws Exception {
        when(restTemplate.getForObject(any(URI.class), eq(Map.class)))
                .thenThrow(HttpServerErrorException.create(HttpStatus.INTERNAL_SERVER_ERROR,
                        "Error sintetico", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8));
        simularResumen();

        consultar(DUENO, "ORGANIZADOR")
                .andExpect(status().isBadGateway())
                .andExpect(content().string(""));

        sinLecturasNiMutaciones();
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLIENTE", "PERSONAL_ACCESO"})
    void rechazaRolesNoAutorizados(String rol) throws Exception {
        consultar("otro-usuario", rol).andExpect(status().isForbidden());
        verifyNoInteractions(restTemplate);
        sinLecturasNiMutaciones();
    }

    @Test
    void rechazaAnonimo() throws Exception {
        mvc.perform(get(RUTA, EVENTO)).andExpect(status().isUnauthorized());
        verifyNoInteractions(restTemplate);
        sinLecturasNiMutaciones();
    }

    @Test
    void rechazaFirmaIncorrecta() throws Exception {
        String invalido = token(DUENO, "ORGANIZADOR", SECRET + "-otra",
                Instant.now().plusSeconds(600));
        mvc.perform(get(RUTA, EVENTO).header("Authorization", "Bearer " + invalido))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(restTemplate);
        sinLecturasNiMutaciones();
    }

    @Test
    void rechazaTokenVencido() throws Exception {
        String vencido = token(DUENO, "ORGANIZADOR", SECRET,
                Instant.now().minusSeconds(600));
        mvc.perform(get(RUTA, EVENTO).header("Authorization", "Bearer " + vencido))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(restTemplate);
        sinLecturasNiMutaciones();
    }

    @Test
    void cabeceraInternaNoSustituyeJwtEnConsultaExterna() throws Exception {
        mvc.perform(get(RUTA, EVENTO).header("X-TicketYa-Internal", "fixture-interna-s03-01"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(restTemplate);
        sinLecturasNiMutaciones();
    }

    private ResultActions consultar(String usuario, String rol) throws Exception {
        return mvc.perform(get(RUTA, EVENTO)
                .header("Authorization", "Bearer " + token(usuario, rol)));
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

    private void simularEvento(Map<String, Object> evento) {
        when(restTemplate.getForObject(argThat((URI uri) ->
                uri != null && uri.getPath().equals("/evento/interno/eventos/" + EVENTO)), eq(Map.class)))
                .thenReturn(evento);
    }

    private void simularResumen() {
        TicketEntity ticket = new TicketEntity();
        ticket.setId(101L);
        ticket.setIdEvento(EVENTO);
        ticket.setIdCliente("cliente-sintetico");
        ticket.setEstadoDevolucion("SIN_SOLICITUD");
        when(ticketRepository.findByIdEventoOrderByIdAsc(EVENTO)).thenReturn(List.of(ticket));
        when(avisoCancelacionService.contarPorEvento(EVENTO)).thenReturn(1L);
    }

    private void sinLecturasNiMutaciones() {
        verifyNoInteractions(ticketRepository, avisoCancelacionService);
        sinMutaciones();
    }

    private void sinMutaciones() {
        verifyNoInteractions(ticketService, compraService, compraRepository,
                entregaAvisoService, bloqueoVentaEventoService);
        verify(avisoCancelacionService, never()).registrar(anyString(), anyString());
        verify(ticketRepository, never()).save(any());
    }
}
