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

/** Base descartable y exclusiva. No usar contra datos del portfolio. */
class EsquemaReproducibleIT {
    private static final String DB = "ticketya_schema_evento_test";
    private static final String URL = "jdbc:postgresql://127.0.0.1:5439/" + DB;
    private static final String PASSWORD = "ticketya-schema-test";

    @Test
    void arrancaSinHibernateDdlYReiniciaSinPerderDatos() throws Exception {
        // Si no es una base nueva, no modificarla: usar otro contenedor descartable.
        try (var conn = DriverManager.getConnection(URL, "postgres", PASSWORD);
             var stmt = conn.createStatement();
             var rs = stmt.executeQuery(
                     "SELECT current_database(), (SELECT count(*) FROM pg_tables WHERE schemaname='public')")) {
            assertTrue(rs.next());
            assertEquals(DB, rs.getString(1));
            assertEquals(0, rs.getLong(2),
                    "El test de instalacion limpia requiere una base dispensable vacia");
        }

        try (ConfigurableApplicationContext ctx = assertDoesNotThrow(this::iniciar,
                "El esquema debe inicializarse antes de que Hibernate lo valide")) {
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            verificarEsquema(jdbc);
            jdbc.update("INSERT INTO evento(id,nombre,estado,publicacion_avisada) VALUES ('schema-test','Preservar','BORRADOR',true)");
        }

        try (ConfigurableApplicationContext ctx = assertDoesNotThrow(this::iniciar,
                "La inicializacion debe ser repetible y conservar los datos")) {
            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            verificarEsquema(jdbc);
            assertEquals(1L, jdbc.queryForObject(
                    "SELECT count(*) FROM evento WHERE id='schema-test' AND nombre='Preservar'", Long.class));
        }
    }

    private ConfigurableApplicationContext iniciar() {
        return new SpringApplicationBuilder(EventoServiceApplication.class)
                .web(WebApplicationType.SERVLET)
                .run(
                        "--server.port=0",
                        "--server.address=127.0.0.1",
                        "--spring.datasource.url=" + URL,
                        "--spring.datasource.username=postgres",
                        "--spring.datasource.password=" + PASSWORD,
                        "--spring.jpa.hibernate.ddl-auto=validate",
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

    private void verificarEsquema(JdbcTemplate jdbc) {
        assertEquals(1L, jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success AND type='SQL'", Long.class));

        for (String tabla : List.of("evento", "participantes", "participante_evento", "aviso_cambio_evento")) {
            assertEquals(1L, jdbc.queryForObject(
                    "SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_name=?",
                    Long.class, tabla), "Falta tabla " + tabla);
        }
        for (String indice : List.of("ix_aviso_cambio_evento_pendiente")) {
            assertEquals(1L, jdbc.queryForObject(
                    "SELECT count(*) FROM pg_indexes WHERE schemaname='public' AND indexname=?",
                    Long.class, indice), "Falta indice " + indice);
        }
    }
}
