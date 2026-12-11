package com.microservicioticket;

import com.ticketya.security.JwtTestKeys;
import com.microservicioticket.Repository.CompraRepository;
import com.microservicioticket.Repository.TicketRepository;
import com.microservicioticket.config.SecurityConfig;
import com.microservicioticket.controller.TicketController;
import com.microservicioticket.entity.TicketEntity;
import com.microservicioticket.service.PagoMockService;
import com.microservicioticket.service.PermisosTicketService;
import com.microservicioticket.service.TicketService;
import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.client.RestTemplate;
import org.yaml.snakeyaml.Yaml;

import java.io.Reader;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Pruebas HTTP con filtros JWT y servicio reales; no utiliza bases de datos ni servicios remotos. */
@WebMvcTest(TicketController.class)
@Import({SecurityConfig.class, TicketService.class, PermisosTicketService.class})
@TestPropertySource(properties = {
        "ticketya.internal.evento-ticket.key=" + RevisionDevolucionAuthorizationTest.INTERNA
})
class RevisionDevolucionAuthorizationTest {

    @org.springframework.test.context.DynamicPropertySource
    static void jwtKeyFiles(org.springframework.test.context.DynamicPropertyRegistry registry) {
        JwtTestKeys.publicProperty(registry);
    }

    static final JwtTestKeys.KeyMaterial KEYS = JwtTestKeys.current();
    static final String INTERNA = "fixture-interna-s03-03";
    private static final String RUTA = "/ticket/{id}/revisar-devolucion";
    private static final long TICKET = 101L;
    private static final String ADMIN = "admin-autenticado";

    @Autowired private MockMvc mvc;
    @MockitoBean private TicketRepository tickets;
    @MockitoBean private CompraRepository compras;
    @MockitoBean private PagoMockService pagos;
    @MockitoBean private RestTemplate restTemplate;

    @ParameterizedTest
    @ValueSource(strings = {"APROBAR", "RECHAZAR"})
    void revisionSinIdentidadEnQueryUsaElAdministradorAutenticado(String decision) throws Exception {
        TicketEntity ticket = simularPendiente();

        verificarRevision(mvc.perform(revision(decision)
                .header("Authorization", bearer(ADMIN, "ADMINISTRADOR"))), ticket, decision);
    }

    @ParameterizedTest
    @ValueSource(strings = {"APROBAR", "RECHAZAR"})
    void clienteAnteriorConIdentidadCoincidenteConservaCompatibilidad(String decision) throws Exception {
        TicketEntity ticket = simularPendiente();

        verificarRevision(mvc.perform(revision(decision)
                .param("idAdministrador", ADMIN)
                .header("Authorization", bearer(ADMIN, "ADMINISTRADOR"))), ticket, decision);
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin-ajeno", "identidad-inexistente", "", " "})
    void identidadDeclaradaDistintaSeRechazaSinEfectos(String declarada) throws Exception {
        TicketEntity ticket = simularPendiente();

        ResultActions respuesta = mvc.perform(revision("APROBAR")
                .param("idAdministrador", declarada)
                .header("Authorization", bearer(ADMIN, "ADMINISTRADOR")));

        verificarRechazo(respuesta, ticket);
    }

    @Test
    void identidadDuplicadaYContradictoriaSeRechazaSinEfectos() throws Exception {
        TicketEntity ticket = simularPendiente();

        ResultActions respuesta = mvc.perform(revision("RECHAZAR")
                .param("idAdministrador", ADMIN, "admin-ajeno")
                .header("Authorization", bearer(ADMIN, "ADMINISTRADOR")));

        verificarRechazo(respuesta, ticket);
    }

    @Test
    void cabecerasDeclaradasPorElClienteNoAlteranLaIdentidad() throws Exception {
        TicketEntity ticket = simularPendiente();

        verificarRevision(mvc.perform(revision("RECHAZAR")
                .header("X-User-Id", "admin-ajeno")
                .header("X-TicketYa-Internal", INTERNA)
                .header("Authorization", bearer(ADMIN, "ADMINISTRADOR"))), ticket, "RECHAZAR");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLIENTE", "ORGANIZADOR", "PERSONAL_ACCESO"})
    void rolInsuficienteNoPuedeRevisarAunqueDeclareUnAdmin(String rol) throws Exception {
        mvc.perform(revision("APROBAR")
                        .param("idAdministrador", ADMIN)
                        .header("Authorization", bearer(ADMIN, rol)))
                .andExpect(status().isForbidden());
        sinLecturasNiEfectos();
    }

    @Test
    void anonimoNoPuedeRevisar() throws Exception {
        mvc.perform(revision("APROBAR").param("idAdministrador", ADMIN))
                .andExpect(status().isUnauthorized());
        sinLecturasNiEfectos();
    }

    @Test
    void claveInternaNoSustituyeAlJwtEnElEndpointExterno() throws Exception {
        mvc.perform(revision("APROBAR")
                        .param("idAdministrador", ADMIN)
                        .header("X-TicketYa-Internal", INTERNA))
                .andExpect(status().isUnauthorized());
        sinLecturasNiEfectos();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void jwtVencidoOFirmaIncorrectaNoPermiteRevisar(boolean vencido) throws Exception {
        String jwt = token(ADMIN, "ADMINISTRADOR", vencido ? KEYS : JwtTestKeys.other(),
                vencido ? Instant.now().minusSeconds(600) : Instant.now().plusSeconds(600));
        mvc.perform(revision("APROBAR")
                        .param("idAdministrador", ADMIN)
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isUnauthorized());
        sinLecturasNiEfectos();
    }

    @Test
    void jwtFirmadoSinAudienciaNoPermiteRevisarNiModificar() throws Exception {
        Instant now = Instant.now();
        String jwt = KEYS.sign(new JWTClaimsSet.Builder().issuer("ticketya")
                .subject(ADMIN).claim("roles", "ADMINISTRADOR")
                .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(120))).build());

        mvc.perform(revision("APROBAR").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isUnauthorized());
        sinLecturasNiEfectos();
    }

    @Test
    void identidadAutenticadaEnBlancoNoPuedeAtribuirLaRevisionAOtro() throws Exception {
        TicketEntity ticket = simularPendiente();

        ResultActions respuesta = mvc.perform(revision("APROBAR")
                .param("idAdministrador", ADMIN)
                .header("Authorization", bearer(" ", "ADMINISTRADOR")));

        assertAll("una identidad vacia no autoriza ninguna revision",
                () -> respuesta.andExpect(result -> {
                    int codigo = result.getResponse().getStatus();
                    assertTrue(codigo == 401 || codigo == 403, "Se esperaba 401/403, fue " + codigo);
                }),
                this::sinLecturasNiEfectos,
                () -> verificarSinCambios(ticket));
    }

    @Test
    void decisionInvalidaConservaElConflictoSinAccederAlRepositorio() throws Exception {
        mvc.perform(revision("OTRA")
                        .param("idAdministrador", ADMIN)
                        .header("Authorization", bearer(ADMIN, "ADMINISTRADOR")))
                .andExpect(status().isConflict());
        sinLecturasNiEfectos();
    }

    @Test
    void faltaDecisionConservaBadRequestSinAccederAlRepositorio() throws Exception {
        mvc.perform(patch(RUTA, TICKET)
                        .param("idAdministrador", ADMIN)
                        .header("Authorization", bearer(ADMIN, "ADMINISTRADOR")))
                .andExpect(status().isBadRequest());
        sinLecturasNiEfectos();
    }

    @Test
    void solicitudNoPendienteConservaConflictoSinCambios() throws Exception {
        TicketEntity ticket = ticket();
        ticket.setEstadoDevolucion("RECHAZADA");
        ticket.setIdAdministradorRevision("admin-historico");
        Instant fecha = Instant.parse("2025-01-01T00:00:00Z");
        ticket.setFechaRevision(fecha);
        when(tickets.findByIdParaRevision(TICKET)).thenReturn(Optional.of(ticket));

        mvc.perform(revision("APROBAR")
                        .param("idAdministrador", ADMIN)
                        .header("Authorization", bearer(ADMIN, "ADMINISTRADOR")))
                .andExpect(status().isConflict());

        verify(tickets).findByIdParaRevision(TICKET);
        verifyNoMoreInteractions(tickets);
        verifyNoInteractions(compras, pagos, restTemplate);
        assertEquals("RECHAZADA", ticket.getEstadoDevolucion());
        assertEquals("admin-historico", ticket.getIdAdministradorRevision());
        assertEquals(fecha, ticket.getFechaRevision());
    }

    @Test
    void ticketInexistenteConservaConflictoSinEfectos() throws Exception {
        when(tickets.findByIdParaRevision(TICKET)).thenReturn(Optional.empty());

        mvc.perform(revision("APROBAR")
                        .param("idAdministrador", ADMIN)
                        .header("Authorization", bearer(ADMIN, "ADMINISTRADOR")))
                .andExpect(status().isConflict());

        verify(tickets).findByIdParaRevision(TICKET);
        verifyNoMoreInteractions(tickets);
        verifyNoInteractions(compras, pagos, restTemplate);
    }

    @Test
    void contratoOpenApiDeclaraIdentidadOpcionalYObsoleta() throws Exception {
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
        Map<?, ?> ruta = (Map<?, ?>) paths.get(RUTA);
        Map<?, ?> operacion = (Map<?, ?>) ruta.get("patch");
        List<?> parametros = (List<?>) operacion.get("parameters");
        Map<?, ?> administrador = parametros.stream().map(p -> (Map<?, ?>) p)
                .filter(p -> "idAdministrador".equals(p.get("name"))).findFirst().orElseThrow();
        assertAll("compatibilidad de identidad declarada",
                () -> assertEquals(Boolean.FALSE, administrador.get("required")),
                () -> assertEquals(Boolean.TRUE, administrador.get("deprecated")),
                () -> assertEquals(List.of("ADMINISTRADOR"), operacion.get("x-roles")),
                () -> assertEquals(List.of(Map.of("bearerAuth", List.of())), operacion.get("security")),
                () -> assertTrue(((Map<?, ?>) operacion.get("responses")).containsKey("403")));
    }

    private MockHttpServletRequestBuilder revision(String decision) {
        return patch(RUTA, TICKET).param("decision", decision);
    }

    private TicketEntity ticket() {
        TicketEntity ticket = new TicketEntity();
        ticket.setId(TICKET);
        ticket.setIdCompra(201L);
        ticket.setIdCliente("cliente-sintetico");
        ticket.setIdEvento("evento-sintetico");
        ticket.setPrecio(new BigDecimal("100.00"));
        ticket.setEstadoDevolucion("PENDIENTE");
        return ticket;
    }

    private TicketEntity simularPendiente() {
        TicketEntity ticket = ticket();
        when(tickets.findByIdParaRevision(TICKET)).thenReturn(Optional.of(ticket));
        when(tickets.save(same(ticket))).thenReturn(ticket);
        return ticket;
    }

    private void verificarRevision(ResultActions respuesta, TicketEntity ticket, String decision) throws Exception {
        String estado = "APROBAR".equals(decision) ? "APROBADA_PENDIENTE_REINTEGRO" : "RECHAZADA";
        respuesta.andExpect(status().isOk())
                .andExpect(jsonPath("$.idAdministradorRevision").value(ADMIN))
                .andExpect(jsonPath("$.estadoDevolucion").value(estado))
                .andExpect(jsonPath("$.fechaRevision").exists());
        verify(tickets).findByIdParaRevision(TICKET);
        verify(tickets).save(same(ticket));
        verifyNoMoreInteractions(tickets);
        verifyNoInteractions(compras, pagos, restTemplate);
        assertEquals(ADMIN, ticket.getIdAdministradorRevision());
        assertEquals(estado, ticket.getEstadoDevolucion());
        assertNotNull(ticket.getFechaRevision());
    }

    private void verificarRechazo(ResultActions respuesta, TicketEntity ticket) {
        assertAll("rechazo antes de leer o modificar el ticket",
                () -> respuesta.andExpect(status().isForbidden()),
                this::sinLecturasNiEfectos,
                () -> verificarSinCambios(ticket));
    }

    private void verificarSinCambios(TicketEntity ticket) {
        assertAll(
                () -> assertEquals("PENDIENTE", ticket.getEstadoDevolucion()),
                () -> assertNull(ticket.getIdAdministradorRevision()),
                () -> assertNull(ticket.getFechaRevision()));
    }

    private void sinLecturasNiEfectos() {
        verifyNoInteractions(tickets, compras, pagos, restTemplate);
    }

    private String bearer(String usuario, String rol) throws Exception {
        return "Bearer " + token(usuario, rol, KEYS, Instant.now().plusSeconds(600));
    }

    private String token(String usuario, String rol, JwtTestKeys.KeyMaterial clave, Instant expira) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer("ticketya").audience("ticketya-api")
                .subject(usuario)
                .claim("roles", rol)
                .issueTime(Date.from(Instant.now().minusSeconds(1200)))
                .expirationTime(Date.from(expira))
                .build();
        return clave.sign(claims);
    }
}
