import com.microservicioticket.TicketServiceApplication;
import com.microservicioticket.service.NotificacionCompraService;
import com.microservicioticket.service.PagoMockService;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Verifica el resultado comprometido en PostgreSQL aislado, con JWT y transacciones reales. */
@SpringBootTest(classes = TicketServiceApplication.class, properties = {
        "spring.datasource.url=jdbc:postgresql://127.0.0.1:5439/ticketya_security_refund_test",
        "spring.datasource.username=postgres",
        "spring.datasource.password=ticketya-schema-test",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.show-sql=false",
        "spring.flyway.baseline-on-migrate=false",
        "spring.devtools.restart.enabled=false",
        "ticketya.demo.seed=false",
        "ticketya.jwt.secret=" + RevisionDevolucionPersistenceIT.SECRET,
        "ticketya.internal.key=fixture-interna-s03-03-persistence"
})
@AutoConfigureMockMvc
class RevisionDevolucionPersistenceIT {
    static final String SECRET = "ticketya-fixture-s03-03-persistence-no-produccion";
    private static final String BASE = "ticketya_security_refund_test";
    private static final String ADMIN = "admin-it-autenticado";
    private static final String RUTA = "/ticket/{id}/revisar-devolucion";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private NotificacionCompraService notificaciones;
    @MockitoBean private PagoMockService pagos;
    @MockitoBean private RestTemplate restTemplate;
    @MockitoBean private StringRedisTemplate redisTemplate;

    private Long idTicket;

    @BeforeEach
    void preparar() {
        assertEquals(BASE, jdbc.queryForObject("SELECT current_database()", String.class));
        idTicket = jdbc.queryForObject("""
                INSERT INTO ticket(id_cliente,id_evento,precio,usado,estado_devolucion)
                VALUES ('cliente-s03-03-it','evento-s03-03-it',100.00,false,'PENDIENTE')
                RETURNING id
                """, Long.class);
        assertNotNull(idTicket);
        clearInvocations(pagos, restTemplate, redisTemplate);
    }

    @AfterEach
    void limpiarFixture() {
        // No efectuar borrados globales ni tocar otra base.
        if (idTicket != null) {
            assertEquals(BASE, jdbc.queryForObject("SELECT current_database()", String.class));
            jdbc.update("DELETE FROM ticket WHERE id = ?", idTicket);
        }
    }

    @ParameterizedTest
    @CsvSource({"APROBAR,APROBADA_PENDIENTE_REINTEGRO", "RECHAZAR,RECHAZADA"})
    void revisionPersisteLaIdentidadAutenticada(String decision, String estado) throws Exception {
        mvc.perform(revision(decision))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idAdministradorRevision").value(ADMIN));

        // El test no es transaccional: esta consulta independiente ve el commit real.
        Map<String, Object> persistido = leerTicket();
        assertEquals(ADMIN, persistido.get("id_administrador_revision"));
        assertEquals(estado, persistido.get("estado_devolucion"));
        assertNotNull(persistido.get("fecha_revision"));
        verifyNoInteractions(pagos, restTemplate, redisTemplate);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void identidadFalsaODuplicadaNoModificaElRegistro(boolean duplicada) throws Exception {
        Map<String, Object> anterior = leerTicket();
        MockHttpServletRequestBuilder request = revision("APROBAR");
        if (duplicada) {
            request.param("idAdministrador", ADMIN, "admin-ajeno");
        } else {
            request.param("idAdministrador", "admin-ajeno");
        }

        mvc.perform(request).andExpect(status().isForbidden());

        assertEquals(anterior, leerTicket());
        verifyNoInteractions(pagos, restTemplate, redisTemplate);
    }

    private Map<String, Object> leerTicket() {
        return jdbc.queryForMap("SELECT * FROM ticket WHERE id = ?", idTicket);
    }

    private MockHttpServletRequestBuilder revision(String decision) throws Exception {
        Instant ahora = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer("ticketya")
                .subject(ADMIN).claim("roles", List.of("ADMINISTRADOR"))
                .issueTime(Date.from(ahora)).expirationTime(Date.from(ahora.plusSeconds(600))).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        jwt.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));
        return patch(RUTA, idTicket).param("decision", decision)
                .header("Authorization", "Bearer " + jwt.serialize());
    }
}
