package com.microserviciolugar;

import com.microserviciolugar.config.SecurityConfig;
import com.microserviciolugar.controller.LugarController;
import com.microserviciolugar.controller.ReservaGeneralController;
import com.microserviciolugar.entity.AsientoEntity;
import com.microserviciolugar.exception.ReservaCuotaNoDisponibleException;
import com.microserviciolugar.entity.ReservaGeneralEntity;
import com.microserviciolugar.security.InternoAuth;
import com.microserviciolugar.service.LugarService;
import com.microserviciolugar.service.ReservaGeneralService;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import com.nimbusds.jwt.JWTClaimsSet;
import com.ticketya.security.JwtPolicy;
import com.ticketya.security.JwtTestKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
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
import java.util.stream.Stream;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

// Real Spring MVC and JWT authorization, with business service doubles.
@WebMvcTest({LugarController.class, ReservaGeneralController.class})
@Import({SecurityConfig.class, InternoAuth.class})
@TestPropertySource(properties = "ticketya.internal.ticket-lugar.key=synthetic-s0307-internal")
class ReservaRolAuthorizationRedTest {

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
        RESERVAR_ASIENTO(200), RESERVAR_GENERAL(201),
        CANCELAR_ASIENTO(200), CANCELAR_GENERAL(200);

        final int exito;
        Operacion(int exito) { this.exito = exito; }
        boolean cancelacionInterna() {
            return this == CANCELAR_ASIENTO || this == CANCELAR_GENERAL;
        }

        MockHttpServletRequestBuilder solicitud() {
            return switch (this) {
                case RESERVAR_ASIENTO -> post("/lugares/reservar")
                        .contentType("application/json")
                        .content("{\"idAsiento\":11,\"idCliente\":\"" + TITULAR + "\"}");
                case RESERVAR_GENERAL -> post("/lugares/sectores/generales/reservar")
                        .contentType("application/json")
                        .content("{\"idSector\":21,\"idCliente\":\"" + TITULAR + "\",\"cantidad\":2}");
                case CANCELAR_ASIENTO -> delete("/lugares/reservas/{idAsiento}", 11)
                        .param("idCliente", TITULAR);
                case CANCELAR_GENERAL -> delete("/lugares/sectores/generales/reservas/{idReserva}", 31)
                        .param("idSector", "21").param("idCliente", TITULAR);
            };
        }
    }

    @Autowired private MockMvc mvc;
    @MockitoBean private LugarService lugares;
    @MockitoBean private ReservaGeneralService generales;

    @BeforeEach
    void preparar() {
        AsientoEntity asiento = new AsientoEntity();
        asiento.setId(11L);
        asiento.setEstado("RESERVADO");
        asiento.setIdClienteReserva(TITULAR);
        asiento.setReservaHasta(Instant.now().plusSeconds(600));
        when(lugares.reservarAsiento(11L, TITULAR)).thenReturn(asiento);

        ReservaGeneralEntity reserva = new ReservaGeneralEntity();
        reserva.setId(31L);
        reserva.setIdCliente(TITULAR);
        reserva.setCantidad(2);
        reserva.setEstado("RESERVADA");
        reserva.setReservaHasta(Instant.now().plusSeconds(600));
        when(generales.reservar(21L, TITULAR, 2)).thenReturn(reserva);
    }

    @ParameterizedTest(name = "{0} - {1}")
    @MethodSource("matriz")
    void exigeRolYTitularidad(Operacion operacion, Actor actor) throws Exception {
        MockHttpServletRequestBuilder request = operacion.solicitud();
        autenticar(request, actor);
        int esperado = esperado(operacion, actor);
        mvc.perform(request).andExpect(status().is(esperado));

        if (esperado == operacion.exito) {
            switch (operacion) {
                case RESERVAR_ASIENTO -> verify(lugares).reservarAsiento(11L, TITULAR);
                case RESERVAR_GENERAL -> verify(generales).reservar(21L, TITULAR, 2);
                case CANCELAR_ASIENTO -> verify(lugares).cancelarReserva(11L, TITULAR);
                case CANCELAR_GENERAL -> verify(generales).cancelar(21L, 31L, TITULAR);
            }
            verifyNoMoreInteractions(lugares, generales);
        } else {
            verifyNoInteractions(lugares, generales);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Operacion.class, names = {"RESERVAR_ASIENTO", "RESERVAR_GENERAL"})
    void falloDeCuotaDevuelve503SinDetalles(Operacion operacion) throws Exception {
        var error = new ReservaCuotaNoDisponibleException(
                new IllegalStateException("Detalle interno sintetico SQL"));
        if (operacion == Operacion.RESERVAR_ASIENTO) {
            when(lugares.reservarAsiento(11L, TITULAR)).thenThrow(error);
        } else {
            when(generales.reservar(21L, TITULAR, 2)).thenThrow(error);
        }
        MockHttpServletRequestBuilder request = operacion.solicitud();
        autenticar(request, Actor.CLIENTE_TITULAR);
        mvc.perform(request)
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().string("No se pudo verificar el limite de reservas"));
    }
}
