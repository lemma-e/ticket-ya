import com.ticketya.security.JwtTestKeys;
import com.microservicioticket.TicketServiceApplication;
import com.microservicioticket.dto.CompraGeneralRequest;
import com.microservicioticket.dto.CompraRequest;
import com.microservicioticket.dto.CompraResponse;
import com.microservicioticket.dto.PrecioSectorResponse;
import com.microservicioticket.service.ColaService;
import com.microservicioticket.service.CompraService;
import com.microservicioticket.service.NotificacionCompraService;
import com.microservicioticket.service.PagoMockService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Solo PostgreSQL descartable en puerto 5438. Ejecutar explicitamente, no en test normal. */
@SpringBootTest(classes = TicketServiceApplication.class, properties = {
        "spring.datasource.url=jdbc:postgresql://127.0.0.1:5438/ticketya_ticket_consistency_test",
        "spring.datasource.username=postgres",
        "spring.datasource.password=ticketya-consistency-test",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.show-sql=false",
        "spring.devtools.restart.enabled=false",
        "ticketya.demo.seed=false",

        "ticketya.internal.evento-ticket.key=test-only-internal-key",
        "ticketya.compra.max-entradas=4"
})
class CompraCommitIT {

    @org.springframework.test.context.DynamicPropertySource
    static void jwtKeyFiles(org.springframework.test.context.DynamicPropertyRegistry registry) {
        JwtTestKeys.publicProperty(registry);
    }

    private static final String JDBC =
            "jdbc:postgresql://127.0.0.1:5438/ticketya_ticket_consistency_test";
    private static final String CLIENTE = "cliente-commit";
    private static final String EVENTO = "evento-commit";

    @Autowired private CompraService service;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private RestTemplate restTemplate;
    @MockitoBean private PagoMockService pagoMockService;
    @MockitoBean private ColaService colaService;
    @MockitoBean private StringRedisTemplate redisTemplate;
    @MockitoBean private NotificacionCompraService notificacionCompraService;

    private final List<EstadoDurable> confirmaciones = new CopyOnWriteArrayList<>();
    private final List<EstadoDurable> retirosFila = new CopyOnWriteArrayList<>();

    private record EstadoDurable(String estado, long tickets) { }

    @BeforeEach
    void preparar() throws Exception {
        assertEquals("ticketya_ticket_consistency_test",
                jdbc.queryForObject("SELECT current_database()", String.class));
        jdbc.update("DELETE FROM ticket");
        jdbc.update("DELETE FROM compra");
        jdbc.update("DELETE FROM evento_bloqueo_venta");
        confirmaciones.clear();
        retirosFila.clear();

        when(restTemplate.getForObject(argThat((URI uri) -> uri != null && uri.getPath().equals("/evento/interno/eventos/" + EVENTO)), eq(Map.class)))
                .thenReturn(Map.of("estado", "PUBLICADO", "demanda", "ALTA"));
        when(restTemplate.getForObject(endsWith("/precio?idEvento=" + EVENTO),
                eq(PrecioSectorResponse.class)))
                .thenReturn(new PrecioSectorResponse(new BigDecimal("19.99")));
        when(pagoMockService.procesarPago(eq(CLIENTE), any(BigDecimal.class))).thenReturn(true);
        when(restTemplate.postForEntity(anyString(), any(), eq(String.class))).thenAnswer(inv -> {
            String url = inv.getArgument(0);
            if (url.endsWith("/asiento/confirmar") || url.endsWith("/generales/confirmar")) {
                confirmaciones.add(leerDesdeOtraConexion());
            }
            return ResponseEntity.ok("ok");
        });
        doAnswer(inv -> {
            retirosFila.add(leerDesdeOtraConexion());
            return null;
        }).when(colaService).finalizarCompra(EVENTO, CLIENTE);
    }

    // Una conexion independiente solo puede ver lo que la transaccion ya comprometio.
    private EstadoDurable leerDesdeOtraConexion() throws Exception {
        try (Connection connection = DriverManager.getConnection(JDBC,
                     "postgres", "ticketya-consistency-test");
             PreparedStatement ps = connection.prepareStatement("""
                     SELECT c.estado, (SELECT count(*) FROM ticket t WHERE t.id_compra=c.id)
                     FROM compra c WHERE c.id_cliente=? AND c.id_evento=?
                     """)) {
            ps.setString(1, CLIENTE);
            ps.setString(2, EVENTO);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return new EstadoDurable("NO_VISIBLE", 0);
                return new EstadoDurable(rs.getString(1), rs.getLong(2));
            }
        }
    }

    private CompraResponse comprar(boolean general) {
        if (general) {
            CompraGeneralRequest r = new CompraGeneralRequest();
            r.setIdCliente(CLIENTE);
            r.setIdEvento(EVENTO);
            r.setIdSector(5L);
            r.setIdReserva(21L);
            r.setCantidad(2);
            r.setMedioPago("TARJETA");
            return service.comprarGeneral(r);
        }
        CompraRequest r = new CompraRequest();
        r.setIdCliente(CLIENTE);
        r.setIdEvento(EVENTO);
        r.setIdSector(5L);
        r.setIdsAsientos(List.of(31L, 32L));
        r.setMedioPago("TARJETA");
        return service.comprar(r);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void lugarSoloConfirmaComprasYTicketsYaComprometidos(boolean general) throws Exception {
        CompraResponse respuesta = comprar(general);
        assertEquals("CONFIRMADA", respuesta.getEstado());
        assertEquals(general ? 1 : 2, confirmaciones.size());
        assertAll(
                () -> assertTrue(confirmaciones.stream().allMatch(
                        new EstadoDurable("PENDIENTE_CONFIRMACION", 2)::equals),
                        "Lugar recibio IDs de una compra aun no visible: " + confirmaciones),
                () -> assertEquals(new EstadoDurable("CONFIRMADA", 2), leerDesdeOtraConexion()));
    }

    @Test
    void siFallaCommitDeCreacionNoSeConfirmaVentaRemota() throws Exception {
        // Falla real en COMMIT, no en saveAndFlush. Nunca ejecutar en la base de la app.
        jdbc.execute("""
                CREATE OR REPLACE FUNCTION ticketya_test_fallar_commit() RETURNS trigger
                LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'fallo de commit de prueba'; END; $$
                """);
        jdbc.execute("""
                CREATE CONSTRAINT TRIGGER ticketya_test_fallar_commit
                AFTER INSERT ON compra DEFERRABLE INITIALLY DEFERRED FOR EACH ROW
                EXECUTE FUNCTION ticketya_test_fallar_commit()
                """);
        try {
            assertThrows(RuntimeException.class, () -> comprar(false));
            assertAll(
                    () -> assertEquals(new EstadoDurable("NO_VISIBLE", 0), leerDesdeOtraConexion()),
                    () -> assertTrue(confirmaciones.isEmpty(),
                            "No se debe confirmar Lugar si el COMMIT local fallo: " + confirmaciones),
                    () -> verify(colaService, never()).finalizarCompra(anyString(), anyString()));
        } finally {
            jdbc.execute("DROP TRIGGER ticketya_test_fallar_commit ON compra");
            jdbc.execute("DROP FUNCTION ticketya_test_fallar_commit()");
        }
    }

    @Test
    void elCasoDeUsoRetiraDeFilaDespuesDelCommitConfirmado() throws Exception {
        CompraResponse respuesta = comprar(false);
        assertEquals("CONFIRMADA", respuesta.getEstado());
        assertEquals(List.of(new EstadoDurable("CONFIRMADA", 2)), retirosFila);
        verify(colaService).finalizarCompra(EVENTO, CLIENTE);
    }

    @Test
    void unaRespuestaAmbiguaConservaCompraPendienteSinRetirarDeFila() throws Exception {
        when(restTemplate.postForEntity(endsWith("/asiento/confirmar"), any(), eq(String.class)))
                .thenThrow(new ResourceAccessException("respuesta perdida de Lugar"));
        CompraResponse respuesta = comprar(false);
        assertEquals("PENDIENTE_CONFIRMACION", respuesta.getEstado());
        assertEquals(new EstadoDurable("PENDIENTE_CONFIRMACION", 2), leerDesdeOtraConexion());
        verify(colaService, never()).finalizarCompra(anyString(), anyString());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void siFallaSegundoCommitSeRecuperanLosMismosTicketsSinCobrar(boolean general) throws Exception {
        jdbc.execute("""
                CREATE OR REPLACE FUNCTION ticketya_test_fallar_confirmacion() RETURNS trigger
                LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'fallo segundo commit de prueba'; END; $$
                """);
        jdbc.execute("""
                CREATE CONSTRAINT TRIGGER ticketya_test_fallar_confirmacion
                AFTER UPDATE ON compra DEFERRABLE INITIALLY DEFERRED FOR EACH ROW
                WHEN (NEW.estado = 'CONFIRMADA')
                EXECUTE FUNCTION ticketya_test_fallar_confirmacion()
                """);
        Long idCompra;
        List<String> qrOriginales;
        List<Long> idsOriginales;
        try {
            assertThrows(RuntimeException.class, () -> comprar(general));
            assertEquals(new EstadoDurable("PENDIENTE_CONFIRMACION", 2), leerDesdeOtraConexion());
            assertEquals(general ? 1 : 2, confirmaciones.size());
            verify(colaService, never()).finalizarCompra(anyString(), anyString());
            idCompra = jdbc.queryForObject("SELECT id FROM compra WHERE id_cliente=? AND id_evento=?",
                    Long.class, CLIENTE, EVENTO);
            qrOriginales = jdbc.queryForList("SELECT qr_code FROM ticket WHERE id_compra=? ORDER BY id",
                    String.class, idCompra);
            idsOriginales = jdbc.queryForList("SELECT id FROM ticket WHERE id_compra=? ORDER BY id",
                    Long.class, idCompra);
        } finally {
            jdbc.execute("DROP TRIGGER ticketya_test_fallar_confirmacion ON compra");
            jdbc.execute("DROP FUNCTION ticketya_test_fallar_confirmacion()");
        }
        CompraResponse recuperada = service.reintentarConfirmacion(idCompra);
        assertEquals("CONFIRMADA", recuperada.getEstado());
        assertEquals(new EstadoDurable("CONFIRMADA", 2), leerDesdeOtraConexion());
        assertEquals(idsOriginales, jdbc.queryForList(
                "SELECT id FROM ticket WHERE id_compra=? ORDER BY id", Long.class, idCompra));
        assertEquals(qrOriginales, jdbc.queryForList(
                "SELECT qr_code FROM ticket WHERE id_compra=? ORDER BY id", String.class, idCompra));
        assertEquals(general ? 2 : 4, confirmaciones.size());
        assertTrue(confirmaciones.stream().allMatch(new EstadoDurable("PENDIENTE_CONFIRMACION", 2)::equals));
        verify(pagoMockService, times(1)).procesarPago(eq(CLIENTE), any(BigDecimal.class));
        assertEquals(List.of(new EstadoDurable("CONFIRMADA", 2)), retirosFila);
    }

    @Test
    void barreraDeCancelacionEntreCommitsImpideConfirmacionNormal() throws Exception {
        // El trigger deja la barrera durable en el primer commit para ejercitar,
        // de forma determinista, el estado que puede observar la segunda fase.
        jdbc.execute("""
                CREATE OR REPLACE FUNCTION ticketya_test_barrera() RETURNS trigger
                LANGUAGE plpgsql AS $$
                BEGIN
                    INSERT INTO evento_bloqueo_venta(id_evento)
                    VALUES (NEW.id_evento) ON CONFLICT DO NOTHING;
                    RETURN NEW;
                END; $$
                """);
        jdbc.execute("""
                CREATE TRIGGER ticketya_test_barrera AFTER INSERT ON compra
                FOR EACH ROW EXECUTE FUNCTION ticketya_test_barrera()
                """);
        try {
            CompraResponse pendiente = comprar(false);
            assertEquals("PENDIENTE_CONFIRMACION", pendiente.getEstado());
            assertEquals(new EstadoDurable("PENDIENTE_CONFIRMACION", 2), leerDesdeOtraConexion());
            assertTrue(confirmaciones.isEmpty());
            assertTrue(retirosFila.isEmpty());
            assertThrows(IllegalStateException.class,
                    () -> service.reintentarConfirmacion(pendiente.getIdCompra()));
            assertTrue(confirmaciones.isEmpty());
            CompraResponse confirmada = service.reintentarParaCancelacion(pendiente.getIdCompra());
            assertEquals("CONFIRMADA", confirmada.getEstado());
            assertEquals(new EstadoDurable("CONFIRMADA", 2), leerDesdeOtraConexion());
            verify(pagoMockService, times(1)).procesarPago(eq(CLIENTE), any(BigDecimal.class));
        } finally {
            jdbc.execute("DROP TRIGGER ticketya_test_barrera ON compra");
            jdbc.execute("DROP FUNCTION ticketya_test_barrera()");
        }
    }

    @Test
    void solicitudesConcurrentesDeLaMismaCompraNoDuplicanPagoNiTickets() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch inicio = new CountDownLatch(1);
        try {
            Future<CompraResponse> uno = executor.submit(() -> {
                inicio.await();
                return comprar(false);
            });
            Future<CompraResponse> dos = executor.submit(() -> {
                inicio.await();
                return comprar(false);
            });
            inicio.countDown();
            CompraResponse a = uno.get(30, TimeUnit.SECONDS);
            CompraResponse b = dos.get(30, TimeUnit.SECONDS);
            assertEquals("CONFIRMADA", a.getEstado());
            assertEquals("CONFIRMADA", b.getEstado());
            assertEquals(a.getIdCompra(), b.getIdCompra());
            assertEquals(a.getTickets().stream().map(t -> t.getQrCode()).sorted().toList(),
                    b.getTickets().stream().map(t -> t.getQrCode()).sorted().toList());
            assertEquals(new EstadoDurable("CONFIRMADA", 2), leerDesdeOtraConexion());
            assertEquals(2, confirmaciones.size());
            verify(pagoMockService, times(1)).procesarPago(eq(CLIENTE), any(BigDecimal.class));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void falloDeFilaNoRevierteCompraConfirmada() throws Exception {
        doThrow(new IllegalStateException("Redis no disponible"))
                .when(colaService).finalizarCompra(EVENTO, CLIENTE);
        CompraResponse respuesta = comprar(true);
        assertEquals("CONFIRMADA", respuesta.getEstado());
        assertEquals(new EstadoDurable("CONFIRMADA", 2), leerDesdeOtraConexion());
        verify(colaService).finalizarCompra(EVENTO, CLIENTE);
    }
}
