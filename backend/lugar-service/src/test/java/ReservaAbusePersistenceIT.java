import com.microserviciolugar.LugarServiceApplication;
import com.microserviciolugar.exception.ReservaAsientoException;
import com.microserviciolugar.service.LugarService;
import com.microserviciolugar.service.ReservaGeneralService;
import com.nimbusds.jwt.JWTClaimsSet;
import com.ticketya.security.JwtPolicy;
import com.ticketya.security.JwtTestKeys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Real committed inventory; production HTTP security and independent reservation transactions. */
@SpringBootTest(classes = LugarServiceApplication.class, properties = {
        "spring.datasource.username=postgres",
        "spring.datasource.password=ticketya-schema-test",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.show-sql=false",
        "spring.flyway.baseline-on-migrate=false",
        "spring.devtools.restart.enabled=false",
        "ticketya.demo.seed=false",
        "ticketya.reservas.limpieza-ms=3600000",
        "ticketya.reservas.max-entradas=4",
        "ticketya.internal.ticket-lugar.key=synthetic-reserva-abuse-persistence",
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=6399"
})
@AutoConfigureMockMvc
class ReservaAbusePersistenceIT {
    private static final String DB = "ticketya_security_reserva_abuse_test";
    private static final int LIMITE = 4;

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private LugarService lugares;
    @Autowired private ReservaGeneralService generales;
    @Autowired private PlatformTransactionManager transactionManager;

    private String evento;
    private String cliente;
    private String auth;
    private Long lugar;
    private Long generalA;
    private Long generalB;
    private Long generalOtroEvento;
    private List<Long> asientosA;
    private List<Long> asientosB;

    @DynamicPropertySource
    static void isolatedConfiguration(DynamicPropertyRegistry registry) {
        int port = Integer.getInteger("ticketya.lugar-security-test.port", -1);
        if (port < 1 || port > 65535 || (port >= 5432 && port <= 5435)) {
            throw new IllegalArgumentException("Usar solo un puerto PostgreSQL aislado");
        }
        registry.add("spring.datasource.url", () -> "jdbc:postgresql://127.0.0.1:" + port + "/" + DB);
        JwtTestKeys.publicProperty(registry);
    }

    @BeforeEach
    void preparar() throws Exception {
        assertEquals(DB, jdbc.queryForObject("SELECT current_database()", String.class));
        evento = "s0308-" + UUID.randomUUID();
        cliente = evento + "-cliente";
        auth = token(cliente, "CLIENTE");
        lugar = jdbc.queryForObject("""
                INSERT INTO lugar(nombre,ciudad) VALUES (?, 'Ciudad sintetica') RETURNING id
                """, Long.class, evento);
        generalA = crearSector("NO_NUMERADO", evento);
        generalB = crearSector("NO_NUMERADO", evento);
        generalOtroEvento = crearSector("NO_NUMERADO", evento + "-otro");
        asientosA = crearAsientos(crearSector("NUMERADO", evento));
        asientosB = crearAsientos(crearSector("NUMERADO", evento));
    }

    private Long crearSector(String tipo, String idEvento) {
        return jdbc.queryForObject("""
                INSERT INTO sector(id_lugar,nombre,id_evento,tipo,cupos,precio,cupos_reservados,cupos_vendidos)
                VALUES (?, ?, ?, ?, 12, 25.00, 0, 0) RETURNING id
                """, Long.class, lugar, tipo, idEvento, tipo);
    }

    private List<Long> crearAsientos(Long sector) {
        List<Long> ids = new ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            ids.add(jdbc.queryForObject("""
                    INSERT INTO asiento(id_sector,fila,columna,estado)
                    VALUES (?, 'A', ?, 'DISPONIBLE') RETURNING id
                    """, Long.class, sector, i));
        }
        return ids;
    }

    @AfterEach
    void limpiarSoloFixtures() {
        if (lugar == null) return;
        assertEquals(DB, jdbc.queryForObject("SELECT current_database()", String.class));
        jdbc.update("DELETE FROM venta_general WHERE id_sector IN (SELECT id FROM sector WHERE id_lugar = ?)", lugar);
        jdbc.update("DELETE FROM reserva_general WHERE id_sector IN (SELECT id FROM sector WHERE id_lugar = ?)", lugar);
        jdbc.update("DELETE FROM asiento WHERE id_sector IN (SELECT id FROM sector WHERE id_lugar = ?)", lugar);
        jdbc.update("DELETE FROM sector WHERE id_lugar = ?", lugar);
        jdbc.update("DELETE FROM lugar WHERE id = ?", lugar);
    }

    @Test
    void aceptaCuatroCuposEnUnaSolicitud() throws Exception {
        reservarCupos(generalA, LIMITE);
        assertEquals(LIMITE, activas(cliente, evento));
        assertEquals(LIMITE, reservados(generalA));
    }

    @Test
    void rechazaCincoCuposEnUnaSolicitud() throws Exception {
        rechazarSinCambios(cupos(generalA, cliente, LIMITE + 1), auth);
    }

    @Test
    void rechazaQuintoAsientoEnElMismoSector() throws Exception {
        reservarAsientos(asientosA, LIMITE);
        rechazarSinCambios(asiento(asientosA.get(4), cliente), auth);
    }

    @Test
    void acumulaCuposEnSolicitudesDelMismoSector() throws Exception {
        reservarCupos(generalA, 2);
        reservarCupos(generalA, 2);
        rechazarSinCambios(cupos(generalA, cliente, 1), auth);
    }

    @Test
    void acumulaCuposDeDistintosSectores() throws Exception {
        reservarCupos(generalA, 3);
        reservarCupos(generalB, 1);
        rechazarSinCambios(cupos(generalB, cliente, 1), auth);
    }

    @Test
    void cuposGeneralesTambienConsumenLimiteDeAsientos() throws Exception {
        reservarCupos(generalA, 3);
        reservarAsientos(asientosA, 1);
        rechazarSinCambios(asiento(asientosB.get(0), cliente), auth);
    }

    @Test
    void asientosTambienConsumenLimiteDeCuposGenerales() throws Exception {
        reservarAsientos(asientosA, 3);
        reservarCupos(generalA, 1);
        rechazarSinCambios(cupos(generalB, cliente, 1), auth);
    }

    @Test
    void acumulaAsientosDeDistintosSectores() throws Exception {
        reservarAsientos(asientosA, 3);
        reservarAsientos(asientosB, 1);
        rechazarSinCambios(asiento(asientosB.get(1), cliente), auth);
    }

    @Test
    void administradorNoPuedeExcederLimiteDelClienteDestinatario() throws Exception {
        reservarCupos(generalA, LIMITE);
        rechazarSinCambios(asiento(asientosA.get(0), cliente), token(evento + "-admin", "ADMINISTRADOR"));
    }

    @Test
    void cancelarAsientoRecuperaCuota() throws Exception {
        reservarAsientos(asientosA, LIMITE);
        assertEquals(200, ejecutar(delete("/lugares/reservas/{idAsiento}", asientosA.get(0))
                .param("idCliente", cliente), auth));
        reservarCupos(generalB, 1);
        assertEquals(LIMITE, activas(cliente, evento));
        assertEquals("DISPONIBLE", jdbc.queryForObject(
                "SELECT estado FROM asiento WHERE id = ?", String.class, asientosA.get(0)));
    }

    @Test
    void cancelarReservaGeneralRecuperaCuota() throws Exception {
        reservarCupos(generalA, LIMITE);
        Long id = idReserva(generalA);
        assertEquals(200, ejecutar(delete("/lugares/sectores/generales/reservas/{idReserva}", id)
                .param("idSector", generalA.toString()).param("idCliente", cliente), auth));
        reservarAsientos(asientosB, LIMITE);
        assertEquals(LIMITE, activas(cliente, evento));
        assertEquals(0, reservados(generalA));
        assertEquals("CANCELADA", jdbc.queryForObject(
                "SELECT estado FROM reserva_general WHERE id = ?", String.class, id));
    }

    @Test
    void asientoVencidoNoConsumeCuotaAunqueNoSeHayaLimpiado() throws Exception {
        reservarAsientos(asientosA, LIMITE);
        jdbc.update("UPDATE asiento SET reserva_hasta = clock_timestamp() - interval '1 minute' WHERE id = ?",
                asientosA.get(0));
        reservarCupos(generalB, 1);
        assertEquals(LIMITE, activas(cliente, evento));
    }

    @Test
    void cuposVencidosDeOtroSectorNoConsumenCuota() throws Exception {
        reservarCupos(generalA, LIMITE);
        jdbc.update("""
                UPDATE reserva_general SET reserva_hasta = clock_timestamp() - interval '1 minute'
                WHERE id = ?
                """, idReserva(generalA));
        reservarCupos(generalB, LIMITE);
        assertEquals(LIMITE, activas(cliente, evento));
        assertEquals(LIMITE, reservados(generalB));
    }

    @Test
    void clientesYEventosDistintosTienenCuotasIndependientes() throws Exception {
        reservarCupos(generalA, LIMITE);
        String otroCliente = evento + "-ajeno";
        assertEquals(201, ejecutar(cupos(generalA, otroCliente, LIMITE), token(otroCliente, "CLIENTE")));
        reservarCupos(generalOtroEvento, LIMITE);
        assertEquals(LIMITE, activas(cliente, evento));
        assertEquals(LIMITE, activas(otroCliente, evento));
        assertEquals(LIMITE, activas(cliente, evento + "-otro"));
        assertEquals(2 * LIMITE, reservados(generalA));
    }

    @Test
    void sectorNumeradoSinEventoNoAdmiteReservas() throws Exception {
        jdbc.update("UPDATE sector SET id_evento = NULL WHERE id_lugar = ? AND tipo = 'NUMERADO'", lugar);
        rechazarSinCambios(asiento(asientosA.get(0), cliente), auth);
    }

    @Test
    void sectorGeneralSinEventoNoAdmiteReservas() throws Exception {
        jdbc.update("UPDATE sector SET id_evento = ' ' WHERE id = ?", generalA);
        rechazarSinCambios(cupos(generalA, cliente, 1), auth);
    }

    @Test
    void ventasConfirmadasNoConsumenCuotaDeRetenciones() throws Exception {
        reservarAsientos(asientosA, 1);
        reservarCupos(generalA, 3);
        Long reserva = idReserva(generalA);
        long ticket = 1000000L + reserva * 10L;
        lugares.confirmarVenta(asientosA.get(0), cliente, ticket);
        generales.confirmar(generalA, reserva, cliente, ticket,
                List.of(ticket + 1, ticket + 2, ticket + 3));

        assertEquals(0, activas(cliente, evento));
        reservarCupos(generalB, LIMITE);
        assertEquals(LIMITE, activas(cliente, evento));
        assertEquals("VENDIDO", jdbc.queryForObject(
                "SELECT estado FROM asiento WHERE id = ?", String.class, asientosA.get(0)));
        assertEquals(3, jdbc.queryForObject(
                "SELECT cupos_vendidos FROM sector WHERE id = ?", Integer.class, generalA));
        assertEquals(0, reservados(generalA));
    }

    @Test
    void rechazoLiberaBloqueoYPermiteUnaReservaDentroDeCuota() throws Exception {
        reservarCupos(generalA, 3);
        rechazarSinCambios(cupos(generalB, cliente, 2), auth);
        reservarCupos(generalB, 1);
        assertEquals(LIMITE, activas(cliente, evento));
    }

    @Test
    void dosInstanciasEsperanElCommitDeLaMismaCuota() throws Exception {
        reservarCupos(generalA, LIMITE - 1);
        try (var otro = nuevoContexto(LIMITE)) {
            ReservaGeneralService generalesB = otro.getBean(ReservaGeneralService.class);
            assertNotSame(generales, generalesB);
            assertNotSame(transactionManager, otro.getBean(PlatformTransactionManager.class));
            assertEquals(DB, otro.getBean(JdbcTemplate.class)
                    .queryForObject("SELECT current_database()", String.class));

            var tx = new TransactionTemplate(transactionManager);
            var pool = Executors.newFixedThreadPool(2);
            var primeraLista = new CountDownLatch(1);
            var permitirCommit = new CountDownLatch(1);
            try {
                var primera = pool.submit(() -> tx.executeWithoutResult(status -> {
                    lugares.reservarAsiento(asientosA.get(0), cliente);
                    primeraLista.countDown();
                    esperar(permitirCommit);
                }));
                assertTrue(primeraLista.await(15, TimeUnit.SECONDS));

                var segunda = pool.submit(() -> {
                    try {
                        generalesB.reservar(generalB, cliente, 1);
                        return 201;
                    } catch (ReservaAsientoException e) {
                        assertEquals(ReservaAsientoException.Motivo.CONFLICTO, e.getMotivo());
                        return 409;
                    }
                });

                // Observe an actual waiting database transaction while A has not committed.
                boolean esperandoCuota = false;
                long hasta = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (System.nanoTime() < hasta && !segunda.isDone()) {
                    Long pendientes = jdbc.queryForObject("""
                            SELECT count(*) FROM pg_locks WHERE locktype = 'advisory'
                            AND NOT granted AND database =
                                (SELECT oid FROM pg_database WHERE datname = current_database())
                            """, Long.class);
                    if (pendientes > 0) {
                        esperandoCuota = true;
                        break;
                    }
                    Thread.sleep(50);
                }
                assertTrue(esperandoCuota, "La otra instancia debe esperar el bloqueo PostgreSQL");
                permitirCommit.countDown();
                primera.get(20, TimeUnit.SECONDS);
                assertEquals(409, segunda.get(20, TimeUnit.SECONDS).intValue());
                assertEquals(LIMITE, activas(cliente, evento));
                assertEquals(0, reservados(generalB));
            } finally {
                permitirCommit.countDown();
                pool.shutdownNow();
                assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void limiteConfiguradoNoEstaFijadoEnCuatro() throws Exception {
        // This is a separate single-policy exercise; do not run mixed limits concurrently.
        try (var otro = nuevoContexto(2)) {
            ReservaGeneralService generalesB = otro.getBean(ReservaGeneralService.class);
            LugarService lugaresB = otro.getBean(LugarService.class);
            generalesB.reservar(generalA, cliente, 2);
            var antes = estadoPersistido();
            ReservaAsientoException error = assertThrows(ReservaAsientoException.class,
                    () -> lugaresB.reservarAsiento(asientosA.get(0), cliente));
            assertEquals(ReservaAsientoException.Motivo.CONFLICTO, error.getMotivo());
            assertEquals(antes, estadoPersistido());
            assertEquals(2, activas(cliente, evento));
        }
    }

    private ConfigurableApplicationContext nuevoContexto(int limite) throws Exception {
        int port = Integer.getInteger("ticketya.lugar-security-test.port", -1);
        if (port < 1 || port > 65535 || (port >= 5432 && port <= 5435)) {
            throw new IllegalArgumentException("Usar solo un puerto PostgreSQL aislado");
        }
        return new SpringApplicationBuilder(LugarServiceApplication.class)
                .web(WebApplicationType.NONE)
                .run("--spring.application.name=lugar-s0308-instancia-b",
                        "--spring.datasource.url=jdbc:postgresql://127.0.0.1:" + port + "/" + DB,
                        "--spring.datasource.username=postgres",
                        "--spring.datasource.password=ticketya-schema-test",
                        "--spring.jpa.hibernate.ddl-auto=validate",
                        "--spring.jpa.show-sql=false",
                        "--spring.flyway.baseline-on-migrate=false",
                        "--spring.devtools.restart.enabled=false",
                        "--ticketya.demo.seed=false",
                        "--ticketya.reservas.limpieza-ms=3600000",
                        "--ticketya.reservas.max-entradas=" + limite,
                        "--ticketya.internal.ticket-lugar.key=synthetic-s0308-instancia-b",
                        "--ticketya.jwt.public-key-file=" + JwtTestKeys.current().publicFile(),
                        "--spring.data.redis.host=127.0.0.1",
                        "--spring.data.redis.port=6399");
    }

    private void esperar(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Espera de prueba agotada");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Espera de prueba interrumpida", e);
        }
    }

    enum Combinacion { NUMERADO_NUMERADO, GENERAL_GENERAL, NUMERADO_GENERAL }

    @ParameterizedTest
    @EnumSource(Combinacion.class)
    void dosSolicitudesConcurrentesCompartenElUltimoCupoDeCuota(Combinacion caso) throws Exception {
        reservarCupos(generalA, LIMITE - 1);
        MockHttpServletRequestBuilder primera = caso == Combinacion.GENERAL_GENERAL
                ? cupos(generalA, cliente, 1) : asiento(asientosA.get(0), cliente);
        MockHttpServletRequestBuilder segunda = caso == Combinacion.NUMERADO_NUMERADO
                ? asiento(asientosB.get(0), cliente) : cupos(generalB, cliente, 1);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch listas = new CountDownLatch(2);
        CountDownLatch salida = new CountDownLatch(1);
        List<Integer> estados;
        try {
            var a = pool.submit(() -> ejecutarConcurrente(primera, listas, salida));
            var b = pool.submit(() -> ejecutarConcurrente(segunda, listas, salida));
            assertTrue(listas.await(10, TimeUnit.SECONDS), "Ambas peticiones deben estar listas");
            salida.countDown();
            estados = List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
        } finally {
            salida.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS), "Las peticiones deben finalizar");
        }

        assertAll("Una unica reserva adicional y contadores consistentes",
                () -> assertEquals(1L, estados.stream().filter(s -> s == 200 || s == 201).count()),
                () -> assertEquals(1L, estados.stream().filter(s -> s == 409).count()),
                () -> assertEquals(LIMITE, activas(cliente, evento)),
                () -> assertEquals(totalGeneralPersistido(generalA), reservados(generalA)),
                () -> assertEquals(totalGeneralPersistido(generalB), reservados(generalB)));
    }

    private int ejecutarConcurrente(MockHttpServletRequestBuilder solicitud,
                                     CountDownLatch listas, CountDownLatch salida) throws Exception {
        listas.countDown();
        if (!salida.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Barrera no liberada");
        return ejecutar(solicitud, auth);
    }

    private void reservarAsientos(List<Long> ids, int cantidad) throws Exception {
        for (int i = 0; i < cantidad; i++) {
            assertEquals(200, ejecutar(asiento(ids.get(i), cliente), auth));
        }
    }

    private void reservarCupos(Long sector, int cantidad) throws Exception {
        assertEquals(201, ejecutar(cupos(sector, cliente, cantidad), auth));
    }

    private void rechazarSinCambios(MockHttpServletRequestBuilder solicitud, String autorizacion) throws Exception {
        var antes = estadoPersistido();
        int estado = ejecutar(solicitud, autorizacion);
        assertAll("El exceso no puede producir reservas ni cambios de inventario",
                () -> assertEquals(409, estado),
                () -> assertEquals(antes, estadoPersistido()));
    }

    private int ejecutar(MockHttpServletRequestBuilder solicitud, String autorizacion) throws Exception {
        return mvc.perform(solicitud.header("Authorization", autorizacion)).andReturn().getResponse().getStatus();
    }

    private MockHttpServletRequestBuilder asiento(Long id, String titular) {
        return post("/lugares/reservar").contentType("application/json")
                .content("""
                        {"idAsiento":%d,"idCliente":"%s"}
                        """.formatted(id, titular));
    }

    private MockHttpServletRequestBuilder cupos(Long sector, String titular, int cantidad) {
        return post("/lugares/sectores/generales/reservar").contentType("application/json")
                .content("""
                        {"idSector":%d,"idCliente":"%s","cantidad":%d}
                        """.formatted(sector, titular, cantidad));
    }

    private String token(String subject, String rol) throws Exception {
        Instant ahora = Instant.now();
        return "Bearer " + JwtTestKeys.current().sign(new JWTClaimsSet.Builder()
                .issuer(JwtPolicy.ISSUER).audience(JwtPolicy.AUDIENCE).subject(subject)
                .claim("roles", rol).issueTime(Date.from(ahora))
                .expirationTime(Date.from(ahora.plusSeconds(300))).build());
    }

    private long activas(String titular, String idEvento) {
        return jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM asiento a JOIN sector s ON s.id = a.id_sector
                        WHERE s.id_evento = ? AND a.cliente_reserva = ?
                        AND a.estado = 'RESERVADO' AND a.reserva_hasta > CURRENT_TIMESTAMP)
                     + (SELECT coalesce(sum(r.cantidad), 0) FROM reserva_general r
                        JOIN sector s ON s.id = r.id_sector WHERE s.id_evento = ?
                        AND r.id_cliente = ? AND r.estado = 'RESERVADA'
                        AND r.reserva_hasta > CURRENT_TIMESTAMP)
                """, Long.class, idEvento, titular, idEvento, titular);
    }

    private int reservados(Long sector) {
        return jdbc.queryForObject("SELECT cupos_reservados FROM sector WHERE id = ?", Integer.class, sector);
    }

    private int totalGeneralPersistido(Long sector) {
        return jdbc.queryForObject("""
                SELECT coalesce(sum(cantidad), 0) FROM reserva_general
                WHERE id_sector = ? AND estado = 'RESERVADA'
                """, Integer.class, sector);
    }

    private Long idReserva(Long sector) {
        return jdbc.queryForObject("""
                SELECT id FROM reserva_general WHERE id_sector = ? AND id_cliente = ? AND estado = 'RESERVADA'
                """, Long.class, sector, cliente);
    }

    private List<List<Map<String, Object>>> estadoPersistido() {
        return List.of(
                jdbc.queryForList("SELECT * FROM sector WHERE id_lugar = ? ORDER BY id", lugar),
                jdbc.queryForList("""
                        SELECT * FROM asiento WHERE id_sector IN (SELECT id FROM sector WHERE id_lugar = ?)
                        ORDER BY id
                        """, lugar),
                jdbc.queryForList("""
                        SELECT * FROM reserva_general WHERE id_sector IN (SELECT id FROM sector WHERE id_lugar = ?)
                        ORDER BY id
                        """, lugar));
    }
}
