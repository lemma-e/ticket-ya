import com.ticketya.security.JwtTestKeys;
import com.microServicioEvento.EventoServiceApplication;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.DriverManager;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Adopta una base historica descartable. Requiere permiso explicito, conserva sus filas. */
class EsquemaLegadoIT {
    private static final String DB = "ticketya_legacy_evento_test";
    private static final String URL = "jdbc:postgresql://127.0.0.1:5439/" + DB;
    private static final String PASSWORD = "ticketya-schema-test";

    @Test
    void adoptaEsquemaLegadoSinPerderDatos() throws Exception {
        try (var conn = DriverManager.getConnection(URL, "postgres", PASSWORD);
             var stmt = conn.createStatement()) {
            try (var rs = stmt.executeQuery("SELECT current_database(), (SELECT count(*) FROM pg_tables WHERE schemaname='public')")) {
                assertTrue(rs.next());
                assertEquals(DB, rs.getString(1));
                assertEquals(0, rs.getLong(2), "Usar exclusivamente una base descartable vacia");
            }
            stmt.execute("""
                CREATE TABLE evento (
                    id VARCHAR(64) PRIMARY KEY, nombre VARCHAR(255), descripcion TEXT,
                    tipo VARCHAR(255), organizador VARCHAR(255), fecha_hora VARCHAR(40),
                    id_lugar BIGINT, estado VARCHAR(255), demanda VARCHAR(255)
                );
                INSERT INTO evento(id,nombre,estado) VALUES ('legacy','Preservar','BORRADOR');
                """);
        }

        // No se adopta un esquema sin historial por accidente.
        assertThrows(Exception.class, () -> {
            try (var ctx = iniciar(false)) {
                fail("La adopcion de una base existente debe ser explicita");
            }
        });
        try (var ctx = iniciar(true)) {
            verificar(ctx.getBean(JdbcTemplate.class));
        }
        // No requiere mantener habilitado el permiso de adopcion.
        try (var ctx = iniciar(false)) {
            verificar(ctx.getBean(JdbcTemplate.class));
        }
    }

    private ConfigurableApplicationContext iniciar(boolean adoptar) {
        return new SpringApplicationBuilder(EventoServiceApplication.class)
                .web(WebApplicationType.SERVLET)
                .run(
                        "--server.port=0",
                        "--server.address=127.0.0.1",
                        "--spring.datasource.url=" + URL,
                        "--spring.datasource.username=postgres",
                        "--spring.datasource.password=" + PASSWORD,
                        "--spring.jpa.hibernate.ddl-auto=validate",
                        "--spring.flyway.baseline-on-migrate=" + adoptar,
                        "--spring.jpa.show-sql=false",
                        "--spring.devtools.restart.enabled=false",
                        "--ticketya.demo.seed=false",
                        "--ticketya.notificaciones.email.habilitado=false",
                        "--ticketya.notificaciones.intervalo-ms=3600000",
                        "--ticketya.reservas.limpieza-ms=3600000",
                        "--spring.cache.type=simple",
                        "--spring.data.redis.host=127.0.0.1",
                        "--spring.data.redis.port=6399",
                        "--spring.mongodb.uri=mongodb://127.0.0.1:27099/ticketya_schema_test?serverSelectionTimeoutMS=1000",
                        "--ticketya.jwt.public-key-file=" + JwtTestKeys.current().publicFile(),
                        "--ticketya.internal.ticket-evento.key=test-only-internal-key");
    }


    private void verificar(JdbcTemplate jdbc) {
        assertEquals(1L, jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success AND type='BASELINE' AND version='0'", Long.class));
        assertEquals(1L, jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success AND type='SQL'", Long.class));
        assertEquals("Preservar", jdbc.queryForObject("SELECT nombre FROM evento WHERE id='legacy'", String.class));
        assertEquals(Boolean.TRUE, jdbc.queryForObject("SELECT publicacion_avisada FROM evento WHERE id='legacy'", Boolean.class));
    }
}
