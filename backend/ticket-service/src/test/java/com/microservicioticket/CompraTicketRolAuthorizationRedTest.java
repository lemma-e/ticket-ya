package com.microservicioticket;

import com.microservicioticket.config.SecurityConfig;
import com.microservicioticket.controller.CompraController;
import com.microservicioticket.controller.TicketController;
import com.microservicioticket.Repository.CompraRepository;
import com.microservicioticket.Repository.TicketRepository;
import com.microservicioticket.dto.CompraResponse;
import com.microservicioticket.entity.CompraEntity;
import com.microservicioticket.entity.TicketEntity;
import com.microservicioticket.service.CompraService;
import com.microservicioticket.service.PermisosTicketService;
import com.microservicioticket.service.TicketService;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;

import java.math.BigDecimal;
import java.util.Optional;
import com.nimbusds.jwt.JWTClaimsSet;
import com.ticketya.security.JwtPolicy;
import com.ticketya.security.JwtTestKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.stream.Stream;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Real role checks and persisted-owner lookup logic, using repository doubles.
@WebMvcTest({CompraController.class, TicketController.class})
@Import({SecurityConfig.class, PermisosTicketService.class})
@TestPropertySource(properties = "ticketya.internal.evento-ticket.key=synthetic-s0307-internal")
class CompraTicketRolAuthorizationRedTest {

    private static final String TITULAR = "cliente-sintetico-s0307";
    private static final String AJENO = "cliente-distinto-s0307";
    private static final String CLAVE_INTERNA = "synthetic-s0307-internal";

    enum Actor {
        CLIENTE_TITULAR("CLIENTE", TITULAR, true),
        ADMINISTRADOR("ADMINISTRADOR", "admin-sintetico", true),
        ORGANIZADOR_MISMO_SUB("ORGANIZADOR", TITULAR, false),
        ACCESO_MISMO_SUB("PERSONAL_ACCESO", TITULAR, false),
        CLIENTE_AJENO("CLIENTE", AJENO, false),
        ORGANIZADOR_AJENO("ORGANIZADOR", AJENO, false),
        ACCESO_AJENO("PERSONAL_ACCESO", AJENO, false),
        SIN_JWT(null, null, false),
        FIRMA_AJENA("CLIENTE", TITULAR, false),
        VENCIDO("CLIENTE", TITULAR, false),
        CLAVE_INTERNA_VALIDA(null, null, false),
        CLAVE_INTERNA_INVALIDA(null, null, false),
        AJENO_CABECERA_FALSA("CLIENTE", AJENO, false);

        final String rol;
        final String sub;
        final boolean autorizado;

        Actor(String rol, String sub, boolean autorizado) {
            this.rol = rol;
            this.sub = sub;
            this.autorizado = autorizado;
        }
    }

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        JwtTestKeys.publicProperty(registry);
    }

    static Stream<Arguments> matriz() {
        return Arrays.stream(Operacion.values())
                .flatMap(operacion -> Arrays.stream(Actor.values())
                        .map(actor -> Arguments.of(operacion, actor)));
    }

    private static void autenticar(MockHttpServletRequestBuilder request, Actor actor) throws Exception {
        if (actor == Actor.CLAVE_INTERNA_VALIDA) {
            request.header("X-TicketYa-Internal", CLAVE_INTERNA);
        }
        if (actor == Actor.CLAVE_INTERNA_INVALIDA || actor == Actor.AJENO_CABECERA_FALSA) {
            request.header("X-TicketYa-Internal", "incorrecta-sintetica");
        }
        if (actor.rol == null) return;
        Instant ahora = Instant.now();
        Instant emitido = actor == Actor.VENCIDO ? ahora.minusSeconds(900) : ahora.minusSeconds(5);
        Instant vence = actor == Actor.VENCIDO ? ahora.minusSeconds(300) : ahora.plusSeconds(300);
        JwtTestKeys.KeyMaterial keys = actor == Actor.FIRMA_AJENA
                ? JwtTestKeys.other() : JwtTestKeys.current();
        String token = keys.sign(new JWTClaimsSet.Builder()
                .issuer(JwtPolicy.ISSUER)
                .audience(JwtPolicy.AUDIENCE)
                .subject(actor.sub)
                .claim("roles", actor.rol)
                .issueTime(Date.from(emitido))
                .expirationTime(Date.from(vence))
                .build());
        request.header("Authorization", "Bearer " + token);
    }

    private static int esperado(Operacion operacion, Actor actor) {
        if (actor.autorizado) return operacion.exito;
        if (actor == Actor.CLAVE_INTERNA_VALIDA && operacion.cancelacionInterna()) {
            return operacion.exito;
        }
        if (actor.rol == null || actor == Actor.FIRMA_AJENA || actor == Actor.VENCIDO) return 401;
        return 403;
    }

    enum Operacion {
        CONSULTAR_COMPRA(200), REINTENTAR_COMPRA(200), CONSULTAR_TICKET(200);

        final int exito;
        Operacion(int exito) { this.exito = exito; }
        boolean cancelacionInterna() { return false; }

        MockHttpServletRequestBuilder solicitud() {
            return switch (this) {
                case CONSULTAR_COMPRA -> get("/ticket/compras/{idCompra}", 41);
                case REINTENTAR_COMPRA -> post("/ticket/compras/{idCompra}/reintentar", 41);
                case CONSULTAR_TICKET -> get("/ticket/{id}", 51);
            };
        }
    }

    @Autowired private MockMvc mvc;
    @MockitoBean private CompraService compras;
    @MockitoBean private TicketService tickets;
    @MockitoBean private CompraRepository compraRepo;
    @MockitoBean private TicketRepository ticketRepo;

    @BeforeEach
    void preparar() {
        CompraEntity compra = new CompraEntity();
        compra.setId(41L);
        compra.setIdCliente(TITULAR);
        compra.setEstado("CONFIRMADA");
        TicketEntity ticket = new TicketEntity();
        ticket.setId(51L);
        ticket.setIdCompra(41L);
        ticket.setIdCliente(TITULAR);
        when(compraRepo.findById(41L)).thenReturn(Optional.of(compra));
        when(ticketRepo.findById(51L)).thenReturn(Optional.of(ticket));
        CompraResponse respuesta = new CompraResponse(41L, "CONFIRMADA", "MOCK",
                new BigDecimal("19.99"), List.of(ticket));
        when(compras.obtenerCompra(41L)).thenReturn(respuesta);
        when(compras.reintentarConfirmacion(41L)).thenReturn(respuesta);
        when(tickets.obtenerTicket(51L)).thenReturn(ticket);
    }

    @ParameterizedTest(name = "{0} - {1}")
    @MethodSource("matriz")
    void exigeRolAntesDeConsultarTitularidad(Operacion operacion, Actor actor) throws Exception {
        MockHttpServletRequestBuilder request = operacion.solicitud();
        autenticar(request, actor);
        int esperado = esperado(operacion, actor);
        mvc.perform(request).andExpect(status().is(esperado));

        // Only valid CLIENTE tokens may reach the ownership query. Admin
        // is an explicit override; invalid roles/tokens must not query it.
        if (actor == Actor.CLIENTE_TITULAR || actor == Actor.CLIENTE_AJENO
                || actor == Actor.AJENO_CABECERA_FALSA) {
            if (operacion == Operacion.CONSULTAR_TICKET) verify(ticketRepo).findById(51L);
            else verify(compraRepo).findById(41L);
            verifyNoMoreInteractions(compraRepo, ticketRepo);
        } else {
            verifyNoInteractions(compraRepo, ticketRepo);
        }

        if (esperado == operacion.exito) {
            switch (operacion) {
                case CONSULTAR_COMPRA -> verify(compras).obtenerCompra(41L);
                case REINTENTAR_COMPRA -> verify(compras).reintentarConfirmacion(41L);
                case CONSULTAR_TICKET -> verify(tickets).obtenerTicket(51L);
            }
            verifyNoMoreInteractions(compras, tickets);
        } else {
            verifyNoInteractions(compras, tickets);
        }
    }
}
