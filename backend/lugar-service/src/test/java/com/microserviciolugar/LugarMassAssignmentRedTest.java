package com.microserviciolugar;

import com.microserviciolugar.config.SecurityConfig;
import com.microserviciolugar.controller.LugarController;
import com.microserviciolugar.entity.LugarEntity;
import com.microserviciolugar.entity.SectorEntity;
import com.microserviciolugar.repository.AsientoRepository;
import com.microserviciolugar.repository.LiberacionAsientoRepository;
import com.microserviciolugar.repository.LugarRepository;
import com.microserviciolugar.repository.SectorRepository;
import com.microserviciolugar.service.LugarService;
import com.microserviciolugar.service.ReservaCuotaService;
import com.nimbusds.jwt.JWTClaimsSet;
import com.ticketya.security.JwtPolicy;
import com.ticketya.security.JwtTestKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Real MVC, JWT verification and service. Repositories are doubles: no database is touched.
@WebMvcTest(LugarController.class)
@Import({SecurityConfig.class, LugarService.class})
@TestPropertySource(properties = {
        "ticketya.internal.ticket-lugar.key=synthetic-mass-assignment-test",
        "ticketya.reservas.limpieza-ms=3600000",
        "ticketya.demo.seed=false"
})
class LugarMassAssignmentRedTest {

    private static final String LUGARES = "/lugares";
    private static final String SECTORES = "/lugares/sectores";
    private static final String ADMIN = "ADMINISTRADOR";
    private static final String LUGAR_VALIDO = """
            {"nombre":"Recinto nuevo","direccion":"Calle sintetica 123","ciudad":"Tandil",
             "latitud":-37.32,"longitud":-59.13}
            """;

    @Autowired private MockMvc mvc;
    @MockitoBean private LugarRepository lugares;
    @MockitoBean private SectorRepository sectores;
    @MockitoBean private AsientoRepository asientos;
    @MockitoBean private LiberacionAsientoRepository liberaciones;
    @MockitoBean private ReservaCuotaService cuota;
    private LugarEntity recintoPersistido;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        JwtTestKeys.publicProperty(registry);
    }

    @BeforeEach
    void prepararRepositorios() {
        recintoPersistido = new LugarEntity();
        recintoPersistido.setId(41L);
        recintoPersistido.setNombre("Recinto oficial");
        recintoPersistido.setDireccion("Direccion oficial");
        recintoPersistido.setCiudad("Ciudad oficial");
        recintoPersistido.setLatitud(-37.0);
        recintoPersistido.setLongitud(-59.0);
        when(lugares.findById(41L)).thenReturn(Optional.of(recintoPersistido));
        when(lugares.existsById(41L)).thenReturn(true);
        when(lugares.save(any(LugarEntity.class))).thenAnswer(invocation -> {
            LugarEntity lugar = invocation.getArgument(0);
            if (lugar.getId() == null) lugar.setId(101L);
            return lugar;
        });
        when(sectores.save(any(SectorEntity.class))).thenAnswer(invocation -> {
            SectorEntity sector = invocation.getArgument(0);
            if (sector.getId() == null) sector.setId(201L);
            return sector;
        });
    }

    private static String jwt(String rol, JwtTestKeys.KeyMaterial keys) throws Exception {
        Instant ahora = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        return keys.sign(new JWTClaimsSet.Builder()
                .issuer(JwtPolicy.ISSUER)
                .audience(JwtPolicy.AUDIENCE)
                .subject("security-test-" + rol)
                .claim("roles", rol)
                .issueTime(Date.from(ahora))
                .expirationTime(Date.from(ahora.plusSeconds(600)))
                .build());
    }

    private MockHttpServletRequestBuilder solicitud(String ruta, String json) {
        return post(ruta).contentType(MediaType.APPLICATION_JSON).content(json);
    }

    private MockHttpServletRequestBuilder autenticada(String ruta, String json, String rol) throws Exception {
        return solicitud(ruta, json).header("Authorization", "Bearer " + jwt(rol, JwtTestKeys.current()));
    }

    private static String sector(String tipo, String referencia, String extra) {
        return """
                {"nombre":"Sector nuevo","tipo":"%s","cupos":20,"precio":19.99,
                 "idEvento":"evento-sintetico","lugar":%s%s}
                """.formatted(tipo, referencia, extra);
    }

    private void sinEscrituras() {
        verify(lugares, never()).save(any());
        verify(sectores, never()).save(any());
        verifyNoInteractions(asientos, liberaciones);
    }

    @Test
    void administradorCreaLugarSinId() throws Exception {
        mvc.perform(autenticada(LUGARES, LUGAR_VALIDO, ADMIN))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(101))
                .andExpect(jsonPath("$.nombre").value("Recinto nuevo"))
                .andExpect(jsonPath("$.ciudad").value("Tandil"));

        verify(lugares).save(argThat(lugar -> "Recinto nuevo".equals(lugar.getNombre())));
        verifyNoInteractions(sectores);
    }

    @ParameterizedTest
    @ValueSource(strings = {"NUMERADO", "NO_NUMERADO"})
    void administradorCreaSectorValidoSinContadores(String tipo) throws Exception {
        mvc.perform(autenticada(SECTORES, sector(tipo, "{\"id\":41}", ""), ADMIN))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(201))
                .andExpect(jsonPath("$.tipo").value(tipo))
                .andExpect(jsonPath("$.precio").value(19.99))
                .andExpect(jsonPath("$.lugar.id").value(41))
                .andExpect(jsonPath("$.cuposReservados").value(0))
                .andExpect(jsonPath("$.cuposVendidos").value(0));

        verify(sectores).save(argThat(s -> s.getCuposReservados() == 0 && s.getCuposVendidos() == 0));
        verify(lugares, never()).save(any());
    }

    @Test
    void conservaReferenciaNumericaComoTextoDePostman() throws Exception {
        mvc.perform(autenticada(SECTORES, sector("NUMERADO", "{\"id\":\"41\"}", ""), ADMIN))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.lugar.id").value(41));
        verify(sectores).save(any(SectorEntity.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"41", "99999", "null"})
    void altaLugarRechazaIdEnviadoPorCliente(String id) throws Exception {
        String json = "{\"id\":" + id + ",\"nombre\":\"No autorizado\",\"ciudad\":\"Otra ciudad\"}";

        mvc.perform(autenticada(LUGARES, json, ADMIN)).andExpect(status().isBadRequest());

        sinEscrituras();
        assertEquals("Recinto oficial", recintoPersistido.getNombre());
        assertEquals("Ciudad oficial", recintoPersistido.getCiudad());
    }

    @Test
    void altaLugarRechazaPropiedadNoDeclarada() throws Exception {
        mvc.perform(autenticada(LUGARES, "{\"nombre\":\"Recinto\",\"estado\":\"VENDIDO\"}", ADMIN))
                .andExpect(status().isBadRequest());
        sinEscrituras();
    }

    static Stream<Arguments> propiedadesSector() {
        return Stream.of("NUMERADO", "NO_NUMERADO").flatMap(tipo -> Stream.of(
                Arguments.of(tipo, ",\"id\":201"),
                Arguments.of(tipo, ",\"id\":null"),
                Arguments.of(tipo, ",\"cuposReservados\":20"),
                Arguments.of(tipo, ",\"cuposVendidos\":20"),
                Arguments.of(tipo, ",\"cuposVendidos\":null"),
                Arguments.of(tipo, ",\"estado\":\"VENDIDO\"")
        ));
    }

    @ParameterizedTest
    @MethodSource("propiedadesSector")
    void altaSectorRechazaPropiedadesControladasPorServidor(String tipo, String extra) throws Exception {
        mvc.perform(autenticada(SECTORES, sector(tipo, "{\"id\":41}", extra), ADMIN))
                .andExpect(status().isBadRequest());
        sinEscrituras();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"id\":41,\"nombre\":\"Recinto manipulado\"}",
            "{\"id\":41,\"direccion\":\"Direccion manipulada\"}",
            "{\"id\":41,\"ciudad\":\"Ciudad manipulada\"}",
            "{\"id\":41,\"latitud\":0}",
            "{\"id\":41,\"longitud\":0}"
    })
    void altaSectorRechazaPropiedadesAnidadasDelLugar(String referencia) throws Exception {
        mvc.perform(autenticada(SECTORES, sector("NUMERADO", referencia, ""), ADMIN))
                .andExpect(status().isBadRequest());
        sinEscrituras();
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "{}", "{\"id\":null}", "{\"id\":0}", "{\"id\":-1}", "{\"id\":99999}",
            "{\"id\":41.5}", "{\"id\":true}", "{\"id\":\"41.0\"}", "{\"id\":9223372036854775808}"})
    void altaSectorRechazaReferenciaInvalidaAntesDeGuardar(String referencia) throws Exception {
        mvc.perform(autenticada(SECTORES, sector("NUMERADO", referencia, ""), ADMIN))
                .andExpect(status().isBadRequest());
        sinEscrituras();
    }

    @Test
    void numeradoConTipoOmitidoYPrecioSinConfigurarConservaContrato() throws Exception {
        String json = """
                {"nombre":"Sector por configurar","lugar":{"id":41},"precio":null}
                """;
        mvc.perform(autenticada(SECTORES, json, ADMIN))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tipo").value("NUMERADO"))
                .andExpect(jsonPath("$.cuposReservados").value(0))
                .andExpect(jsonPath("$.cuposVendidos").value(0));

        verify(sectores).save(argThat(s -> s.getPrecio() == null && s.getLugar() == recintoPersistido));
    }

    @Test
    void sectorSeAsociaAlLugarPersistidoNoAlObjetoDelJson() throws Exception {
        mvc.perform(autenticada(SECTORES, sector("NUMERADO", "{\"id\":41}", ""), ADMIN))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.lugar.nombre").value("Recinto oficial"));

        verify(sectores).save(argThat(s -> s.getLugar() == recintoPersistido));
        verify(lugares, never()).save(any());
    }

    static Stream<Arguments> permisos() {
        return Stream.of(LUGARES, SECTORES).flatMap(ruta -> Stream.of(
                Arguments.of(ruta, "CLIENTE"),
                Arguments.of(ruta, "ORGANIZADOR"),
                Arguments.of(ruta, "PERSONAL_ACCESO")
        ));
    }

    private String cuerpoValido(String ruta) {
        return LUGARES.equals(ruta) ? LUGAR_VALIDO : sector("NUMERADO", "{\"id\":41}", "");
    }

    @ParameterizedTest
    @MethodSource("permisos")
    void soloAdministradorPuedeCrear(String ruta, String rol) throws Exception {
        mvc.perform(autenticada(ruta, cuerpoValido(ruta), rol)).andExpect(status().isForbidden());
        sinEscrituras();
    }

    @ParameterizedTest
    @ValueSource(strings = {LUGARES, SECTORES})
    void rechazaAnonimo(String ruta) throws Exception {
        mvc.perform(solicitud(ruta, cuerpoValido(ruta))).andExpect(status().isUnauthorized());
        sinEscrituras();
    }

    @ParameterizedTest
    @ValueSource(strings = {LUGARES, SECTORES})
    void claveInternaNoSustituyeJwtAdministrativo(String ruta) throws Exception {
        mvc.perform(solicitud(ruta, cuerpoValido(ruta))
                        .header("X-TicketYa-Internal", "synthetic-mass-assignment-test"))
                .andExpect(status().isUnauthorized());
        sinEscrituras();
    }

    @ParameterizedTest
    @ValueSource(strings = {LUGARES, SECTORES})
    void rechazaFirmaIncorrecta(String ruta) throws Exception {
        mvc.perform(solicitud(ruta, cuerpoValido(ruta))
                        .header("Authorization", "Bearer " + jwt(ADMIN, JwtTestKeys.other())))
                .andExpect(status().isUnauthorized());
        sinEscrituras();
    }
}
