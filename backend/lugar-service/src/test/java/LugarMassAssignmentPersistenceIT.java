import com.microserviciolugar.LugarServiceApplication;
import com.nimbusds.jwt.JWTClaimsSet;
import com.ticketya.security.JwtPolicy;
import com.ticketya.security.JwtTestKeys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real PostgreSQL commits in a dedicated synthetic database, not a transactional mock. */
@SpringBootTest(classes = LugarServiceApplication.class, properties = {
        "spring.datasource.username=postgres",
        "spring.datasource.password=ticketya-schema-test",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.show-sql=false",
        "spring.flyway.baseline-on-migrate=false",
        "spring.devtools.restart.enabled=false",
        "ticketya.demo.seed=false",
        "ticketya.reservas.limpieza-ms=3600000",
        "ticketya.internal.ticket-lugar.key=synthetic-mass-assignment-persistence",
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=6399"
})
@AutoConfigureMockMvc
class LugarMassAssignmentPersistenceIT {
    private static final String DB = "ticketya_security_lugar_test";
    private static final String ADMIN = "ADMINISTRADOR";
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;

    private String marca;
    private Long idLugar;
    private Long idSector;
    private Map<String, Object> lugarAnterior;
    private Map<String, Object> sectorAnterior;
    private List<Long> conteosAnteriores;

    @DynamicPropertySource
    static void isolatedConfiguration(DynamicPropertyRegistry registry) {
        int port = Integer.getInteger("ticketya.lugar-security-test.port", 5439);
        if (port < 1 || port > 65535 || (port >= 5432 && port <= 5435)) {
            throw new IllegalArgumentException("Usar solo un puerto PostgreSQL aislado");
        }
        registry.add("spring.datasource.url", () -> "jdbc:postgresql://127.0.0.1:" + port + "/" + DB);
        JwtTestKeys.publicProperty(registry);
    }

    @BeforeEach
    void preparar() {
        assertEquals(DB, jdbc.queryForObject("SELECT current_database()", String.class));
        marca = "s0306-" + UUID.randomUUID();
        idLugar = jdbc.queryForObject("""
                INSERT INTO lugar(nombre,direccion,ciudad,latitud,longitud)
                VALUES (?, 'Direccion original', 'Ciudad original', -37.0, -59.0)
                RETURNING id
                """, Long.class, marca);
        idSector = jdbc.queryForObject("""
                INSERT INTO sector(id_lugar,nombre,id_evento,tipo,cupos,precio,cupos_reservados,cupos_vendidos)
                VALUES (?, ?, ?, 'NO_NUMERADO',20,99.00,2,3)
                RETURNING id
                """, Long.class, idLugar, marca + "-sector-original", marca);
        assertNotNull(idLugar);
        assertNotNull(idSector);
        lugarAnterior = leerLugar();
        sectorAnterior = leerSector();
        conteosAnteriores = conteos();
    }

    @AfterEach
    void limpiarSoloFixtures() {
        if (marca == null) return;
        assertEquals(DB, jdbc.queryForObject("SELECT current_database()", String.class));
        jdbc.update("DELETE FROM sector WHERE id_evento = ?", marca);
        if (idLugar != null) jdbc.update("DELETE FROM lugar WHERE id = ?", idLugar);
        jdbc.update("DELETE FROM lugar WHERE nombre = ?", marca + "-nuevo");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void altaConIdExistenteOAjenoNoModificaNiInsertaLugar(boolean existente) throws Exception {
        long id = existente ? idLugar : Long.MAX_VALUE;
        mvc.perform(solicitud("/lugares",
                        "{\"id\":" + id + ",\"nombre\":\"" + marca + "-nuevo\",\"ciudad\":\"Alterada\"}", ADMIN))
                .andExpect(status().isBadRequest());
        sinCambios();
    }

    @Test
    void altaSectorConIdExistenteNoSobrescribeContadores() throws Exception {
        mvc.perform(solicitud("/lugares/sectores",
                        sector("NO_NUMERADO", "{\"id\":" + idLugar + "}", ",\"id\":" + idSector), ADMIN))
                .andExpect(status().isBadRequest());
        sinCambios();
    }

    @ParameterizedTest
    @CsvSource({
            "NUMERADO,cuposReservados", "NUMERADO,cuposVendidos",
            "NO_NUMERADO,cuposReservados", "NO_NUMERADO,cuposVendidos"
    })
    void altaSectorNoPuedeAsignarContadores(String tipo, String propiedad) throws Exception {
        mvc.perform(solicitud("/lugares/sectores",
                        sector(tipo, "{\"id\":" + idLugar + "}", ",\"" + propiedad + "\":99"), ADMIN))
                .andExpect(status().isBadRequest());
        sinCambios();
    }

    @Test
    void referenciaAnidadaNoModificaLugarExistente() throws Exception {
        mvc.perform(solicitud("/lugares/sectores",
                        sector("NUMERADO", "{\"id\":" + idLugar + ",\"nombre\":\"Alterado\",\"ciudad\":\"Alterada\"}", ""), ADMIN))
                .andExpect(status().isBadRequest());
        sinCambios();
    }

    @Test
    void referenciaInexistenteNoInsertaSector() throws Exception {
        mvc.perform(solicitud("/lugares/sectores",
                        sector("NUMERADO", "{\"id\":" + Long.MAX_VALUE + "}", ""), ADMIN))
                .andExpect(status().isBadRequest());
        sinCambios();
    }

    @Test
    void clienteSinRolAdministrativoNoInsertaSector() throws Exception {
        mvc.perform(solicitud("/lugares/sectores",
                        sector("NUMERADO", "{\"id\":" + idLugar + "}", ""), "CLIENTE"))
                .andExpect(status().isForbidden());
        sinCambios();
    }

    @Test
    void lugarLegitimoObtieneIdGeneradoYPreservaElAnterior() throws Exception {
        mvc.perform(solicitud("/lugares", """
                {"nombre":"%s-nuevo","direccion":"Direccion nueva","ciudad":" Ciudad nueva ",
                 "latitud":-37.1,"longitud":-59.1}
                """.formatted(marca), ADMIN))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.ciudad").value("Ciudad nueva"));

        Map<String, Object> nuevo = jdbc.queryForMap("SELECT * FROM lugar WHERE nombre = ?", marca + "-nuevo");
        assertNotEquals(idLugar, nuevo.get("id"));
        assertEquals("Ciudad nueva", nuevo.get("ciudad"));
        assertEquals(lugarAnterior, leerLugar());
        assertEquals(sectorAnterior, leerSector());
        assertEquals(conteosAnteriores.get(0) + 1, conteos().get(0));
        assertEquals(conteosAnteriores.subList(1, 6), conteos().subList(1, 6));
    }

    @ParameterizedTest
    @ValueSource(strings = {"NUMERADO", "NO_NUMERADO"})
    void sectorLegitimoPersisteReferenciaRealYContadoresEnCero(String tipo) throws Exception {
        mvc.perform(solicitud("/lugares/sectores",
                        sector(tipo, "{\"id\":\"" + idLugar + "\"}", ""), ADMIN))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.lugar.nombre").value(marca))
                .andExpect(jsonPath("$.lugar.ciudad").value("Ciudad original"))
                .andExpect(jsonPath("$.cuposReservados").value(0))
                .andExpect(jsonPath("$.cuposVendidos").value(0));

        Map<String, Object> nuevo = jdbc.queryForMap(
                "SELECT * FROM sector WHERE id_evento = ? AND nombre = ?", marca, marca + "-sector-nuevo");
        assertNotEquals(idSector, nuevo.get("id"));
        assertEquals(idLugar, nuevo.get("id_lugar"));
        assertEquals(tipo, nuevo.get("tipo"));
        assertEquals(0, nuevo.get("cupos_reservados"));
        assertEquals(0, nuevo.get("cupos_vendidos"));
        assertEquals(new BigDecimal("19.99"), nuevo.get("precio"));
        assertEquals(lugarAnterior, leerLugar());
        assertEquals(sectorAnterior, leerSector());
        assertEquals(conteosAnteriores.get(0), conteos().get(0));
        assertEquals(conteosAnteriores.get(1) + 1, conteos().get(1));
        assertEquals(conteosAnteriores.subList(2, 6), conteos().subList(2, 6));
    }

    @Test
    void patchCiudadPermitidoMantieneElRestoDelRecintoYLosSectores() throws Exception {
        mvc.perform(patch("/lugares/{idLugar}/ciudad", idLugar)
                        .param("ciudad", " Ciudad actualizada ")
                        .header("Authorization", "Bearer " + jwt(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ciudad").value("Ciudad actualizada"));

        var esperado = new java.util.HashMap<>(lugarAnterior);
        esperado.put("ciudad", "Ciudad actualizada");
        assertEquals(esperado, leerLugar());
        assertEquals(sectorAnterior, leerSector());
        assertEquals(conteosAnteriores, conteos());
    }

    private String sector(String tipo, String lugar, String extra) {
        return """
                {"nombre":"%s-sector-nuevo","tipo":"%s","cupos":20,
                 "precio":19.99,"idEvento":"%s","lugar":%s%s}
                """.formatted(marca, tipo, marca, lugar, extra);
    }

    private MockHttpServletRequestBuilder solicitud(String ruta, String json, String rol) throws Exception {
        return post(ruta).contentType(MediaType.APPLICATION_JSON).content(json)
                .header("Authorization", "Bearer " + jwt(rol));
    }

    private static String jwt(String rol) throws Exception {
        Instant ahora = Instant.now();
        return JwtTestKeys.current().sign(new JWTClaimsSet.Builder()
                .issuer(JwtPolicy.ISSUER).audience(JwtPolicy.AUDIENCE).subject("s0306-" + rol)
                .claim("roles", rol).issueTime(Date.from(ahora))
                .expirationTime(Date.from(ahora.plusSeconds(600))).build());
    }

    private Map<String, Object> leerLugar() {
        return jdbc.queryForMap("SELECT * FROM lugar WHERE id = ?", idLugar);
    }

    private Map<String, Object> leerSector() {
        return jdbc.queryForMap("SELECT * FROM sector WHERE id = ?", idSector);
    }

    private List<Long> conteos() {
        return List.of("lugar", "sector", "asiento", "reserva_general", "venta_general", "liberacion_asiento")
                .stream().map(tabla -> jdbc.queryForObject("SELECT count(*) FROM " + tabla, Long.class)).toList();
    }

    private void sinCambios() {
        assertEquals(lugarAnterior, leerLugar());
        assertEquals(sectorAnterior, leerSector());
        assertEquals(conteosAnteriores, conteos());
    }
}
