package com.microserviciocliente;

import com.microserviciocliente.config.SecurityConfig;
import com.microserviciocliente.controller.ClienteController;
import com.microserviciocliente.entity.ClienteEntity;
import com.microserviciocliente.entity.PreferenciasEntity;
import com.microserviciocliente.servise.ClienteService;
import com.microserviciocliente.servise.LoginService;
import com.microserviciocliente.servise.NotificacionService;
import com.microserviciocliente.servise.PreferenciasService;
import com.microserviciocliente.servise.RecomendacionService;
import jakarta.servlet.Filter;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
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

// Minimal web context: production security and controller, no database or mailer.
@SpringJUnitWebConfig(classes = ClienteRolAuthorizationRedTest.Config.class)
@TestPropertySource(properties = "ticketya.internal.evento-cliente.key=synthetic-s0307-internal")
class ClienteRolAuthorizationRedTest {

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

    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({SecurityConfig.class, ClienteController.class})
    static class Config {}

    private static final String EMAIL = "nuevo@example.test";

    enum Operacion {
        PERFIL(200), EMAIL(200), PREFERENCIAS(201), RECOMENDACIONES(200), NOTIFICACIONES(200);

        final int exito;
        Operacion(int exito) { this.exito = exito; }
        boolean cancelacionInterna() { return false; }

        MockHttpServletRequestBuilder solicitud() {
            return switch (this) {
                case PERFIL -> get("/clientes/{id}", TITULAR);
                case EMAIL -> patch("/clientes/{id}/email", TITULAR)
                        .contentType("application/json")
                        .content("{\"email\":\"" + ClienteRolAuthorizationRedTest.EMAIL + "\"}");
                case PREFERENCIAS -> post("/clientes/preferencias")
                        .contentType("application/json")
                        .content("{\"idCliente\":\"" + TITULAR + "\",\"idEvento\":\"evento-sintetico\"}");
                case RECOMENDACIONES -> get("/clientes/{id}/recomendaciones", TITULAR);
                case NOTIFICACIONES -> get("/clientes/{id}/notificaciones", TITULAR);
            };
        }
    }

    @Autowired private WebApplicationContext context;
    @MockitoBean private ClienteService clientes;
    @MockitoBean private PreferenciasService preferencias;
    @MockitoBean private NotificacionService notificaciones;
    @MockitoBean private RecomendacionService recomendaciones;
    @MockitoBean private LoginService login;
    private MockMvc mvc;

    @BeforeEach
    void preparar() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        ClienteEntity cliente = new ClienteEntity(TITULAR, "Cuenta sintetica", EMAIL, null, null);
        when(clientes.findById(TITULAR)).thenReturn(cliente);
        when(clientes.actualizarEmail(TITULAR, EMAIL)).thenReturn(cliente);
        when(preferencias.savePreferencia(any(PreferenciasEntity.class))).thenAnswer(call -> {
            PreferenciasEntity p = call.getArgument(0);
            p.setId("preferencia-sintetica");
            return p;
        });
        when(recomendaciones.obtenerRecomendaciones(TITULAR)).thenReturn(List.of());
        when(notificaciones.listarPorCliente(TITULAR)).thenReturn(List.of());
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
                case PERFIL -> verify(clientes).findById(TITULAR);
                case EMAIL -> verify(clientes).actualizarEmail(TITULAR, EMAIL);
                case PREFERENCIAS -> verify(preferencias).savePreferencia(argThat(p ->
                        TITULAR.equals(p.getIdCliente()) && "evento-sintetico".equals(p.getIdEvento())));
                case RECOMENDACIONES -> verify(recomendaciones).obtenerRecomendaciones(TITULAR);
                case NOTIFICACIONES -> verify(notificaciones).listarPorCliente(TITULAR);
            }
            verifyNoMoreInteractions(clientes, preferencias, notificaciones, recomendaciones, login);
        } else {
            verifyNoInteractions(clientes, preferencias, notificaciones, recomendaciones, login);
        }
    }
}
