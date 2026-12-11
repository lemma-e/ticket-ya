package com.microservicioticket;

import com.microservicioticket.Repository.CompraRepository;
import com.microservicioticket.Repository.TicketRepository;
import com.microservicioticket.config.SecurityConfig;
import com.microservicioticket.controller.TicketController;
import com.microservicioticket.service.PagoMockService;
import com.microservicioticket.service.PermisosTicketService;
import com.microservicioticket.service.TicketService;
import com.nimbusds.jwt.JWTClaimsSet;
import com.ticketya.security.JwtPolicy;
import com.ticketya.security.JwtTestKeys;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;
import java.util.Date;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// No database, real security filter chain and real TicketService.
abstract class EscaneoEventoScopeFixture {
    static final String OPERADOR = "acceso-sintetico-s0309";
    static final String AJENO = "otro-acceso-sintetico-s0309";
    static final String EVENTO_A = "evento-s0309-a";
    static final String EVENTO_B = "evento-s0309-b";
    static final String EVENTO_C = "evento-s0309-c";
    static final String CLAVE_INTERNA = "fixture-interna-s0309-no-produccion";

    @Autowired MockMvc mvc;
    @MockitoBean TicketRepository tickets;
    @MockitoBean CompraRepository compras;
    @MockitoBean PagoMockService pagos;
    @MockitoBean RestTemplate restTemplate;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        JwtTestKeys.publicProperty(registry);
    }

    record Caso(String nombre, String rol, String sub, String evento,
                String claveInterna, boolean suplantar, boolean vencido,
                boolean firmaAjena, int esperado) {
        @Override public String toString() { return nombre; }
    }

    static Caso caso(String nombre, String rol, String sub, String evento, int esperado) {
        return new Caso(nombre, rol, sub, evento, null, false, false, false, esperado);
    }

    void comprobar(Caso caso) throws Exception {
        MockHttpServletRequestBuilder request = post("/ticket/escanearQrcode")
                .param("qrCode", "QR-INEXISTENTE-SINTETICO-S0309")
                .param("idEvento", caso.evento());
        if (caso.claveInterna() != null) {
            request.header("X-TicketYa-Internal", caso.claveInterna());
        }
        if (caso.suplantar()) {
            request.header("X-User-Id", OPERADOR)
                    .param("idOperador", OPERADOR);
        }
        if (caso.rol() != null) {
            Instant ahora = Instant.now();
            Instant emitido = caso.vencido() ? ahora.minusSeconds(900) : ahora.minusSeconds(5);
            Instant vence = caso.vencido() ? ahora.minusSeconds(300) : ahora.plusSeconds(300);
            JwtTestKeys.KeyMaterial keys = caso.firmaAjena() ? JwtTestKeys.other() : JwtTestKeys.current();
            String jwt = keys.sign(new JWTClaimsSet.Builder()
                    .issuer(JwtPolicy.ISSUER).audience(JwtPolicy.AUDIENCE)
                    .subject(caso.sub()).claim("roles", caso.rol())
                    .issueTime(Date.from(emitido)).expirationTime(Date.from(vence)).build());
            request.header("Authorization", "Bearer " + jwt);
        }

        mvc.perform(request).andExpect(status().is(caso.esperado()));
        if (caso.esperado() == 401 || caso.esperado() == 403) {
            // Scope must be enforced BEFORE checking whether a QR exists.
            verifyNoInteractions(tickets, compras, pagos, restTemplate);
        } else {
            // An authorized operator can look up the QR, but it is missing.
            assertFalse(mockingDetails(tickets).getInvocations().isEmpty(),
                    "El operador autorizado debe poder consultar el QR");
            verifyNoInteractions(compras, pagos, restTemplate);
        }
    }
}

@WebMvcTest(TicketController.class)
@Import({SecurityConfig.class, TicketService.class, PermisosTicketService.class})
@TestPropertySource(properties = {
        "ticketya.internal.evento-ticket.key=" + EscaneoEventoScopeFixture.CLAVE_INTERNA,
        "ticketya.acceso.id=" + EscaneoEventoScopeFixture.OPERADOR,
        "ticketya.acceso.event-ids=" + EscaneoEventoScopeFixture.EVENTO_A + "," + EscaneoEventoScopeFixture.EVENTO_B
})
class EscaneoEventoScopeRedTest extends EscaneoEventoScopeFixture {
    static Stream<Caso> matriz() {
        return Stream.of(
                caso("asignado_a", "PERSONAL_ACCESO", OPERADOR, EVENTO_A, 404),
                caso("asignado_b", "PERSONAL_ACCESO", OPERADOR, EVENTO_B, 404),
                caso("no_asignado", "PERSONAL_ACCESO", OPERADOR, EVENTO_C, 403),
                caso("id_evento_mayusculas_no_equivale", "PERSONAL_ACCESO", OPERADOR, "EVENTO-S0309-A", 403),
                caso("operador_ajeno_evento_asignado", "PERSONAL_ACCESO", AJENO, EVENTO_A, 403),
                caso("operador_ajeno_evento_no_asignado", "PERSONAL_ACCESO", AJENO, EVENTO_C, 403),
                caso("admin_global", "ADMINISTRADOR", "admin-sintetico", EVENTO_C, 404),
                caso("cliente_mismo_sub", "CLIENTE", OPERADOR, EVENTO_A, 403),
                caso("organizador_mismo_sub", "ORGANIZADOR", OPERADOR, EVENTO_A, 403),
                caso("anonimo", null, null, EVENTO_A, 401),
                new Caso("clave_interna_sola", null, null, EVENTO_A, CLAVE_INTERNA, false, false, false, 401),
                new Caso("clave_interna_invalida", null, null, EVENTO_A, "incorrecta", false, false, false, 401),
                new Caso("evento_ajeno_con_cabecera", "PERSONAL_ACCESO", OPERADOR, EVENTO_C, null, true, false, false, 403),
                new Caso("operador_ajeno_con_cabecera", "PERSONAL_ACCESO", AJENO, EVENTO_A, null, true, false, false, 403),
                new Caso("jwt_vencido", "PERSONAL_ACCESO", OPERADOR, EVENTO_A, null, false, true, false, 401),
                new Caso("jwt_firma_ajena", "PERSONAL_ACCESO", OPERADOR, EVENTO_A, null, false, false, true, 401),
                new Caso("clave_interna_no_amplia_scope", "PERSONAL_ACCESO", OPERADOR, EVENTO_C, CLAVE_INTERNA, false, false, false, 403)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("matriz")
    void exigeAsignacionAntesDeConsultarQr(Caso caso) throws Exception {
        comprobar(caso);
    }
}

@WebMvcTest(TicketController.class)
@Import({SecurityConfig.class, TicketService.class, PermisosTicketService.class})
@TestPropertySource(properties = {
        "ticketya.internal.evento-ticket.key=" + EscaneoEventoScopeFixture.CLAVE_INTERNA,
        "ticketya.acceso.id=" + EscaneoEventoScopeFixture.OPERADOR,
        "ticketya.acceso.event-ids="
})
class EscaneoEventoSinAsignacionRedTest extends EscaneoEventoScopeFixture {
    static Stream<Caso> matriz() {
        return Stream.of(
                caso("operador_sin_asignaciones", "PERSONAL_ACCESO", OPERADOR, EVENTO_A, 403),
                caso("admin_sin_asignaciones", "ADMINISTRADOR", "admin-sintetico", EVENTO_A, 404)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("matriz")
    void sinAsignacionesDeniegaAlOperador(Caso caso) throws Exception {
        comprobar(caso);
    }
}
