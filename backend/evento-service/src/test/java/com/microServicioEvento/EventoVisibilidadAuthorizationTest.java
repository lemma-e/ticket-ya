package com.microServicioEvento;

import com.microServicioEvento.config.SecurityConfig;
import com.microServicioEvento.controller.EventoController;
import com.microServicioEvento.entity.EventoEntity;
import com.microServicioEvento.entity.EventoParticipanteEntity;
import com.microServicioEvento.entity.ParticipanteEntity;
import com.microServicioEvento.repository.CambioAvisoRepository;
import com.microServicioEvento.repository.EventoParticipanteRepositoy;
import com.microServicioEvento.repository.EventoRepository;
import com.microServicioEvento.repository.ParticipanteRepository;
import com.microServicioEvento.service.EventoBusquedaService;
import com.microServicioEvento.service.EventoCacheVersion;
import com.microServicioEvento.service.EventoService;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(EventoController.class)
@Import({SecurityConfig.class, EventoService.class})
@TestPropertySource(properties = {
        "ticketya.jwt.secret=" + EventoVisibilidadAuthorizationTest.SECRET,
        "ticketya.internal.key=" + EventoVisibilidadAuthorizationTest.INTERNA
})
class EventoVisibilidadAuthorizationTest {

    // Fixtures sinteticas; no se usan secretos ni servicios del entorno real.
    static final String SECRET = "ticketya-fixture-s03-02-jwt-hs256-no-produccion";
    static final String INTERNA = "fixture-interna-s03-02";
    private static final String EVENTO = "evento-sintetico";
    private static final String DUENO = "organizador-1";
    private static final String PARTICIPANTE = "participante-sintetico";
    private static final String NOMBRE = "Nombre privado de prueba";

    @Autowired private MockMvc mvc;
    @MockitoBean private EventoRepository eventoRepository;
    @MockitoBean private EventoParticipanteRepositoy relaciones;
    @MockitoBean private ParticipanteRepository participantes;
    @MockitoBean private CambioAvisoRepository cambios;
    @MockitoBean private RestTemplate restTemplate;
    @MockitoBean private EventoBusquedaService busqueda;
    @MockitoBean private EventoCacheVersion version;
    // La aplicacion habilita caching; estas dos consultas no lo utilizan.
    @MockitoBean private CacheManager cacheManager;

    enum Ruta {
        DETALLE("/evento/{id}", ""),
        PARTICIPANTES("/evento/{id}/participantes", "Evento no encontrado");

        final String path;
        final String cuerpo404;

        Ruta(String path, String cuerpo404) {
            this.path = path;
            this.cuerpo404 = cuerpo404;
        }
    }

    enum Actor {
        ANONIMO(null, null),
        CLIENTE(DUENO, "CLIENTE"),
        AJENO("organizador-2", "ORGANIZADOR"),
        PROPIETARIO(DUENO, "ORGANIZADOR"),
        ADMIN("admin-1", "ADMINISTRADOR");

        final String usuario;
        final String rol;

        Actor(String usuario, String rol) {
            this.usuario = usuario;
            this.rol = rol;
        }
    }

    static Stream<Arguments> matriz() {
        return Arrays.stream(Ruta.values()).flatMap(ruta ->
                Stream.of("BORRADOR", "PUBLICADO", "AGOTADO", "SUSPENDIDO",
                        "CANCELADO", "FINALIZADO").flatMap(estado ->
                        Arrays.stream(Actor.values()).map(actor -> {
                            boolean permitido = "PUBLICADO".equals(estado)
                                    || "AGOTADO".equals(estado)
                                    || actor == Actor.PROPIETARIO
                                    || actor == Actor.ADMIN;
                            return Arguments.of(ruta, estado, actor, permitido);
                        })));
    }

    @ParameterizedTest(name = "{0} | {1} | {2} | permitido={3}")
    @MethodSource("matriz")
    void respetaMatrizDeVisibilidad(Ruta ruta, String estado, Actor actor,
                                   boolean permitido) throws Exception {
        simularEvento(estado);
        MockHttpServletRequestBuilder request = get(ruta.path, EVENTO);
        if (actor != Actor.ANONIMO) {
            request.header("Authorization", "Bearer " + token(actor.usuario, actor.rol,
                    SECRET, Instant.now().plusSeconds(600)));
        }
        if (actor == Actor.AJENO) {
            // Ni parametros ni cabeceras del cliente pueden cambiar la identidad.
            request.param("idOrganizador", DUENO).header("X-User-Id", DUENO);
        }

        ResultActions respuesta = mvc.perform(request);
        if (permitido) {
            respuesta.andExpect(status().isOk());
            if (ruta == Ruta.DETALLE) {
                respuesta.andExpect(jsonPath("$.id").value(EVENTO))
                        .andExpect(jsonPath("$.estado").value(estado))
                        .andExpect(jsonPath("$.nombre").value(NOMBRE));
                verifyNoInteractions(relaciones, participantes);
            } else {
                respuesta.andExpect(jsonPath("$[0].id").value(PARTICIPANTE))
                        .andExpect(jsonPath("$[0].nombre").value(NOMBRE));
                verify(relaciones).findByIdEvento(EVENTO);
                verify(participantes).findAllById(List.of(PARTICIPANTE));
                verifyNoMoreInteractions(relaciones, participantes);
            }
        } else {
            respuesta.andExpect(status().isNotFound())
                    .andExpect(content().string(ruta.cuerpo404));
            verifyNoInteractions(relaciones, participantes);
        }
        soloLecturaEvento();
    }

    @ParameterizedTest
    @EnumSource(Ruta.class)
    void inexistenteTieneLaMismaRespuestaQueOculto(Ruta ruta) throws Exception {
        when(eventoRepository.findById(EVENTO)).thenReturn(Optional.empty());
        mvc.perform(get(ruta.path, EVENTO))
                .andExpect(status().isNotFound())
                .andExpect(content().string(ruta.cuerpo404));
        verifyNoInteractions(relaciones, participantes);
        soloLecturaEvento();
    }

    @ParameterizedTest
    @EnumSource(Ruta.class)
    void claveInternaNoOtorgaPermisosEnRutaPublica(Ruta ruta) throws Exception {
        simularEvento("BORRADOR");
        mvc.perform(get(ruta.path, EVENTO).header("X-TicketYa-Internal", INTERNA))
                .andExpect(status().isNotFound())
                .andExpect(content().string(ruta.cuerpo404));
        verifyNoInteractions(relaciones, participantes);
        soloLecturaEvento();
    }

    static Stream<Arguments> estadosNoPublicosDesconocidos() {
        return Arrays.stream(Ruta.values()).flatMap(ruta ->
                Stream.of(Arguments.of(ruta, "ESTADO_DESCONOCIDO"),
                        Arguments.of(ruta, null)));
    }

    @ParameterizedTest(name = "{0} | estado={1}")
    @MethodSource("estadosNoPublicosDesconocidos")
    void estadoInesperadoNoSePublicaPorDefecto(Ruta ruta, String estado) throws Exception {
        simularEvento(estado);
        mvc.perform(get(ruta.path, EVENTO))
                .andExpect(status().isNotFound())
                .andExpect(content().string(ruta.cuerpo404));
        verifyNoInteractions(relaciones, participantes);
        soloLecturaEvento();
    }

    static Stream<Arguments> tokensInvalidos() {
        return Arrays.stream(Ruta.values()).flatMap(ruta ->
                Stream.of(Arguments.of(ruta, false), Arguments.of(ruta, true)));
    }

    @ParameterizedTest(name = "{0} | vencido={1}")
    @MethodSource("tokensInvalidos")
    void jwtInvalidoNoPermiteSuplantarAlPropietario(Ruta ruta, boolean vencido)
            throws Exception {
        simularEvento("BORRADOR");
        String jwt = token(DUENO, "ORGANIZADOR", vencido ? SECRET : SECRET + "-otra",
                vencido ? Instant.now().minusSeconds(600) : Instant.now().plusSeconds(600));
        mvc.perform(get(ruta.path, EVENTO).header("Authorization", "Bearer " + jwt))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(eventoRepository, relaciones, participantes,
                cambios, restTemplate, busqueda, version);
    }

    @ParameterizedTest
    @ValueSource(strings = {"BORRADOR", "PUBLICADO", "AGOTADO", "SUSPENDIDO", "CANCELADO", "FINALIZADO"})
    void claveInternaPermiteConsultarTodosLosEstadosConProyeccionMinima(String estado)
            throws Exception {
        simularEvento(estado);

        mvc.perform(get("/evento/interno/eventos/{id}", EVENTO)
                        .header("X-TicketYa-Internal", INTERNA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(EVENTO))
                .andExpect(jsonPath("$.nombre").value(NOMBRE))
                .andExpect(jsonPath("$.fechaHora").value("2030-01-01T20:00:00"))
                .andExpect(jsonPath("$.estado").value(estado))
                .andExpect(jsonPath("$.demanda").value("ALTA"))
                .andExpect(jsonPath("$.organizador").value(DUENO))
                .andExpect(jsonPath("$.*", hasSize(6)))
                .andExpect(jsonPath("$.descripcion").doesNotExist())
                .andExpect(jsonPath("$.publicacionAvisada").doesNotExist());

        verifyNoInteractions(relaciones, participantes);
        soloLecturaEvento();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"clave-incorrecta"})
    void endpointInternoRequiereClaveCorrecta(String clave) throws Exception {
        MockHttpServletRequestBuilder request = get("/evento/interno/eventos/{id}", EVENTO);
        if (clave != null) request.header("X-TicketYa-Internal", clave);

        mvc.perform(request).andExpect(status().isUnauthorized());

        sinLecturas();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMINISTRADOR", "ORGANIZADOR"})
    void jwtNoReemplazaClaveInterna(String rol) throws Exception {
        mvc.perform(get("/evento/interno/eventos/{id}", EVENTO)
                        .header("Authorization", "Bearer " + token(DUENO, rol,
                                SECRET, Instant.now().plusSeconds(600))))
                .andExpect(status().isForbidden());

        sinLecturas();
    }

    @Test
    void claveValidaConEventoInexistenteDevuelve404() throws Exception {
        when(eventoRepository.findById(EVENTO)).thenReturn(Optional.empty());

        mvc.perform(get("/evento/interno/eventos/{id}", EVENTO)
                        .header("X-TicketYa-Internal", INTERNA))
                .andExpect(status().isNotFound())
                .andExpect(content().string(""));

        verifyNoInteractions(relaciones, participantes);
        soloLecturaEvento();
    }

    @Test
    void prefijoInternoExactoNoSeInterpretaComoIdPublico() throws Exception {
        mvc.perform(get("/evento/interno")).andExpect(status().isUnauthorized());
        sinLecturas();
    }

    private void sinLecturas() {
        verifyNoInteractions(eventoRepository, relaciones, participantes,
                cambios, restTemplate, busqueda, version);
    }

    private void simularEvento(String estado) {
        EventoEntity evento = new EventoEntity();
        evento.setId(EVENTO);
        evento.setOrganizador(DUENO);
        evento.setEstado(estado);
        evento.setNombre(NOMBRE);
        evento.setDemanda("ALTA");
        evento.setDescripcion("Descripcion interna de prueba");
        evento.setTipo("RECITAL");
        evento.setIdLugar(99L);
        evento.setFechaHora("2030-01-01T20:00:00");
        when(eventoRepository.findById(EVENTO)).thenReturn(Optional.of(evento));
        when(relaciones.findByIdEvento(EVENTO)).thenReturn(List.of(
                new EventoParticipanteEntity("relacion-1", EVENTO, PARTICIPANTE)));
        when(participantes.findAllById(List.of(PARTICIPANTE))).thenReturn(List.of(
                new ParticipanteEntity(PARTICIPANTE, NOMBRE)));
    }

    private void soloLecturaEvento() {
        verify(eventoRepository).findById(EVENTO);
        verifyNoMoreInteractions(eventoRepository);
        verifyNoInteractions(cambios, restTemplate, busqueda, version);
    }

    private String token(String usuario, String rol, String clave, Instant expira)
            throws Exception {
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
