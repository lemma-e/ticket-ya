import com.microserviciolugar.LugarServiceApplication;
import com.nimbusds.jwt.JWTClaimsSet;
import com.ticketya.security.JwtPolicy;
import com.ticketya.security.JwtTestKeys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real committed rows with production web and service authorization, on a synthetic database. */
@SpringBootTest(classes = LugarServiceApplication.class, properties = {
        "spring.datasource.username=postgres",
        "spring.datasource.password=ticketya-schema-test",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.show-sql=false",
        "spring.flyway.baseline-on-migrate=false",
        "spring.devtools.restart.enabled=false",
        "ticketya.demo.seed=false",
        "ticketya.reservas.limpieza-ms=3600000",
        "ticketya.internal.ticket-lugar.key=synthetic-reserva-role-persistence",
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=6399"
})
@AutoConfigureMockMvc
class ReservaRolOwnershipPersistenceIT {
    private static final String DB = "ticketya_security_reserva_rol_test";
    private static final String INTERNAL = "synthetic-reserva-role-persistence";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;

    private String marca;
    private String titular;
    private Long lugar;
    private Long numerado;
    private Long general;
    private Long asiento;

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
        marca = "s0307-" + UUID.randomUUID();
        titular = marca + "-cliente";
        lugar = jdbc.queryForObject("""
                INSERT INTO lugar(nombre,ciudad) VALUES (?, 'Ciudad sintetica') RETURNING id
                """, Long.class, marca);
        numerado = crearSector("NUMERADO");
        general = crearSector("NO_NUMERADO");
        asiento = jdbc.queryForObject("""
                INSERT INTO asiento(id_sector,fila,columna,estado)
                VALUES (?, 'A', 1, 'DISPONIBLE') RETURNING id
                """, Long.class, numerado);
    }

    private Long crearSector(String tipo) {
        return jdbc.queryForObject("""
                INSERT INTO sector(id_lugar,nombre,id_evento,tipo,cupos,precio,cupos_reservados,cupos_vendidos)
                VALUES (?, ?, ?, ?, 10, 25.00, 0, 0) RETURNING id
                """, Long.class, lugar, marca + "-" + tipo, marca, tipo);
    }

    @AfterEach
    void limpiarSoloFixtures() {
        if (lugar == null) return;
        assertEquals(DB, jdbc.queryForObject("SELECT current_database()", String.class));
        jdbc.update("DELETE FROM reserva_general WHERE id_sector = ?", general);
        jdbc.update("DELETE FROM asiento WHERE id_sector = ?", numerado);
        jdbc.update("DELETE FROM sector WHERE id_lugar = ?", lugar);
        jdbc.update("DELETE FROM lugar WHERE id = ?", lugar);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ORGANIZADOR", "PERSONAL_ACCESO"})
    void rolIncorrectoNoRetieneAsientosNiCupos(String rol) throws Exception {
        var antes = estadoPersistido();
        mvc.perform(autenticar(reservarAsiento(), rol, titular))
                .andExpect(status().isForbidden());
        assertEquals(antes, estadoPersistido());

        mvc.perform(autenticar(reservarGeneral(), rol, titular))
                .andExpect(status().isForbidden());
        assertEquals(antes, estadoPersistido());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ORGANIZADOR", "PERSONAL_ACCESO"})
    void mismoSubjectConRolIncorrectoNoLiberaReservas(String rol) throws Exception {
        Long reserva = reservarComoCliente();
        var antes = estadoPersistido();

        mvc.perform(autenticar(cancelarAsiento(titular), rol, titular))
                .andExpect(status().isForbidden());
        assertEquals(antes, estadoPersistido());

        mvc.perform(autenticar(cancelarGeneral(reserva, titular), rol, titular))
                .andExpect(status().isForbidden());
        assertEquals(antes, estadoPersistido());
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLIENTE", "ADMINISTRADOR", "INTERNO"})
    void cancelacionLegitimaLiberaAmbosTiposDeReserva(String actor) throws Exception {
        Long reserva = reservarComoCliente();

        mvc.perform(autenticar(cancelarAsiento(titular), actor, titular))
                .andExpect(status().isOk());
        mvc.perform(autenticar(cancelarGeneral(reserva, titular), actor, titular))
                .andExpect(status().isOk());

        var fila = jdbc.queryForMap("SELECT * FROM asiento WHERE id = ?", asiento);
        assertEquals("DISPONIBLE", fila.get("estado"));
        assertNull(fila.get("cliente_reserva"));
        assertNull(fila.get("reserva_hasta"));
        assertEquals("CANCELADA", jdbc.queryForObject(
                "SELECT estado FROM reserva_general WHERE id = ?", String.class, reserva));
        assertEquals(0, jdbc.queryForObject(
                "SELECT cupos_reservados FROM sector WHERE id = ?", Integer.class, general));
        assertEquals(0, jdbc.queryForObject(
                "SELECT cupos_vendidos FROM sector WHERE id = ?", Integer.class, general));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLIENTE", "ADMINISTRADOR", "INTERNO"})
    void niRolPermitidoNiClaveInternaSuprimenTitularidadPersistida(String actor) throws Exception {
        Long reserva = reservarComoCliente();
        String ajeno = marca + "-ajeno";
        var antes = estadoPersistido();

        // The request identity matches the caller for CLIENTE, but not the stored owner.
        mvc.perform(autenticar(cancelarAsiento(ajeno), actor, ajeno))
                .andExpect(status().isConflict());
        assertEquals(antes, estadoPersistido());

        mvc.perform(autenticar(cancelarGeneral(reserva, ajeno), actor, ajeno))
                .andExpect(status().isConflict());
        assertEquals(antes, estadoPersistido());
    }

    private Long reservarComoCliente() throws Exception {
        mvc.perform(autenticar(reservarAsiento(), "CLIENTE", titular))
                .andExpect(status().isOk());
        mvc.perform(autenticar(reservarGeneral(), "CLIENTE", titular))
                .andExpect(status().isCreated());

        assertEquals(titular, jdbc.queryForObject(
                "SELECT cliente_reserva FROM asiento WHERE id = ?", String.class, asiento));
        assertEquals("RESERVADO", jdbc.queryForObject(
                "SELECT estado FROM asiento WHERE id = ?", String.class, asiento));
        assertEquals(2, jdbc.queryForObject(
                "SELECT cupos_reservados FROM sector WHERE id = ?", Integer.class, general));
        return jdbc.queryForObject("""
                SELECT id FROM reserva_general WHERE id_sector = ? AND id_cliente = ? AND estado = 'RESERVADA'
                """, Long.class, general, titular);
    }

    private MockHttpServletRequestBuilder reservarAsiento() {
        return post("/lugares/reservar").contentType("application/json")
                .content("""
                        {"idAsiento":%d,"idCliente":"%s"}
                        """.formatted(asiento, titular));
    }

    private MockHttpServletRequestBuilder reservarGeneral() {
        return post("/lugares/sectores/generales/reservar").contentType("application/json")
                .content("""
                        {"idSector":%d,"idCliente":"%s","cantidad":2}
                        """.formatted(general, titular));
    }

    private MockHttpServletRequestBuilder cancelarAsiento(String cliente) {
        return delete("/lugares/reservas/{idAsiento}", asiento).param("idCliente", cliente);
    }

    private MockHttpServletRequestBuilder cancelarGeneral(Long reserva, String cliente) {
        return delete("/lugares/sectores/generales/reservas/{idReserva}", reserva)
                .param("idSector", general.toString()).param("idCliente", cliente);
    }

    private MockHttpServletRequestBuilder autenticar(MockHttpServletRequestBuilder solicitud,
                                                      String actor, String subject) throws Exception {
        if ("INTERNO".equals(actor)) return solicitud.header("X-TicketYa-Internal", INTERNAL);
        String sub = "ADMINISTRADOR".equals(actor) ? marca + "-admin" : subject;
        Instant ahora = Instant.now();
        String token = JwtTestKeys.current().sign(new JWTClaimsSet.Builder()
                .issuer(JwtPolicy.ISSUER).audience(JwtPolicy.AUDIENCE).subject(sub)
                .claim("roles", actor).issueTime(Date.from(ahora))
                .expirationTime(Date.from(ahora.plusSeconds(300))).build());
        return solicitud.header("Authorization", "Bearer " + token);
    }

    private List<List<Map<String, Object>>> estadoPersistido() {
        return List.of(
                jdbc.queryForList("SELECT * FROM sector WHERE id_lugar = ? ORDER BY id", lugar),
                jdbc.queryForList("SELECT * FROM asiento WHERE id_sector = ? ORDER BY id", numerado),
                jdbc.queryForList("SELECT * FROM reserva_general WHERE id_sector = ? ORDER BY id", general),
                jdbc.queryForList("SELECT * FROM venta_general WHERE id_sector = ? ORDER BY id_ticket", general),
                jdbc.queryForList("SELECT * FROM liberacion_asiento WHERE id_asiento = ? ORDER BY id_ticket", asiento));
    }
}
