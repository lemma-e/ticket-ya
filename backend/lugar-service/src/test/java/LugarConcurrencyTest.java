import com.ticketya.security.JwtTestKeys;
import com.microserviciolugar.LugarServiceApplication;
import com.microserviciolugar.entity.AsientoEntity;
import com.microserviciolugar.entity.SectorEntity;
import com.microserviciolugar.repository.AsientoRepository;
import com.microserviciolugar.repository.SectorRepository;
import com.microserviciolugar.service.LugarService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean; // <--- IMPORTANTE
import org.springframework.data.redis.core.StringRedisTemplate; // <--- IMPORTANTE
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "TICKETYA_TEST_DB", matches = "AISLADA")
@SpringBootTest(classes = LugarServiceApplication.class,
                properties = {"spring.datasource.url=jdbc:postgresql://localhost:5436/ticketya_lugares_test",
                                "spring.jpa.hibernate.ddl-auto=validate"
                            })
public class
LugarConcurrencyTest {

    @org.springframework.test.context.DynamicPropertySource
    static void jwtKeyFiles(org.springframework.test.context.DynamicPropertyRegistry registry) {
        JwtTestKeys.publicProperty(registry);
    }

    @org.junit.jupiter.api.BeforeAll
    static void setupTimeZone() {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
        System.out.println("🕒 TimeZone forzado a UTC para el Test");
    }

    @Autowired
    private LugarService lugarService;
    @Autowired
    private AsientoRepository asientoRepository;
    @Autowired
    private SectorRepository sectorRepository;
    @Autowired
    private com.microserviciolugar.repository.VentaGeneralRepository ventaGeneralRepository;
    @Autowired
    private com.microserviciolugar.service.ReservaGeneralService servicioGeneral;
    private com.microserviciolugar.service.ReservaGeneralService contextoGeneral() {
        return servicioGeneral;
    }
    @Autowired
    private com.microserviciolugar.service.ReporteSectorLugarService
            reporteSectorLugarService;


    @MockitoBean
    private StringRedisTemplate redisTemplate;

    @BeforeEach
    void setupRedisMock() {
        Mockito.when(redisTemplate.opsForValue())
                .thenThrow(new RedisConnectionFailureException("Redis no disponible"));
        Mockito.when(redisTemplate.delete(Mockito.anyString()))
                .thenThrow(new RedisConnectionFailureException("Redis no disponible"));
    }

    @Test
    public void testNoDobleVenta() throws InterruptedException {
        SectorEntity sector = new SectorEntity();
        sector.setNombre("VIP");
        sector.setIdEvento("evento-prueba-" + java.util.UUID.randomUUID());
        sector = sectorRepository.save(sector);

        AsientoEntity asiento = new AsientoEntity();
        asiento.setSector(sector);
        asiento.setEstado("DISPONIBLE");
        // Guardamos el asiento y obtenemos su ID generado por la DB
        asiento = asientoRepository.save(asiento);
        Long idAsiento = asiento.getId();

        // 2. Configurar la concurrencia
        int hilos = 15;
        ExecutorService executor = Executors.newFixedThreadPool(hilos);
        CountDownLatch latch = new CountDownLatch(1);
        AtomicInteger exitos = new AtomicInteger(0);
        AtomicInteger fallos = new AtomicInteger(0);

        for (int i = 0; i < hilos; i++) {
            String clienteId = "cli-" + i;
            executor.execute(() -> {
                try {
                    latch.await(); // Sincroniza el inicio de todos los hilos
                    lugarService.reservarAsiento(idAsiento, clienteId);
                    exitos.incrementAndGet();
                } catch (Exception e) {
                    // Imprimimos la excepción solo para debuggear si vuelve a fallar
                    // System.out.println("Error en hilo: " + e.getMessage());
                    fallos.incrementAndGet();
                }
            });
        }

        // 3. Ejecución y Cierre
        latch.countDown(); // Dispara todos los hilos al mismo tiempo
        executor.shutdown();
        assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS));

        // 4. Verificación Final
        System.out.println("--- RESULTADO CONCURRENCIA ---");
        System.out.println("Exitos: " + exitos.get() + " | Fallos: " + fallos.get());

        assertEquals(1, exitos.get(), "Solo un cliente debe lograr la reserva");
        assertEquals(hilos - 1, fallos.get(), "El resto debe haber fallado por bloqueo de DB");
    }
    @Test
    public void testDosConfirmacionesNoVendenDosVecesElMismoAsiento() throws InterruptedException {
        SectorEntity sector = new SectorEntity();
        sector.setNombre("Platea test confirmacion");
        sector.setIdEvento("evento-prueba-" + java.util.UUID.randomUUID());
        sector.setTipo("NUMERADO");
        sector = sectorRepository.save(sector);

        AsientoEntity asiento = new AsientoEntity();
        asiento.setSector(sector);
        asiento.setFila("U");
        asiento.setColumna(99);
        asiento.setEstado("DISPONIBLE");
        Long idAsiento = asientoRepository.saveAndFlush(asiento).getId();
        lugarService.reservarAsiento(idAsiento, "cliente-test");

        int hilos = 2;
        ExecutorService ejecutor = Executors.newFixedThreadPool(hilos);
        CountDownLatch inicio = new CountDownLatch(1);
        AtomicInteger confirmaciones = new AtomicInteger(0);
        for (int i = 0; i < hilos; i++) {
            final long idTicket = 10000L + i;
            ejecutor.execute(() -> {
                try {
                    inicio.await();
                    lugarService.confirmarVenta(idAsiento, "cliente-test", idTicket);
                    confirmaciones.incrementAndGet();
                } catch (Exception ex) {
                    // Solo puede ganar una transaccion
                }
            });
        }
        inicio.countDown();
        ejecutor.shutdown();
        assertTrue(ejecutor.awaitTermination(20, TimeUnit.SECONDS));
        AsientoEntity vendido = asientoRepository.findById(idAsiento).orElseThrow();
        assertEquals(1, confirmaciones.get());
        assertEquals("VENDIDO", vendido.getEstado());
        assertNotNull(vendido.getIdTicketVendido());
    }

    @Test
    public void testUltimoCupoGeneralSoloSeReservaUnaVez() throws InterruptedException {
        com.microserviciolugar.service.ReservaGeneralService serviceGeneral =
                contextoGeneral();
        SectorEntity sector = new SectorEntity();
        sector.setNombre("Campo general prueba concurrencia");
        sector.setIdEvento("evento-prueba-" + java.util.UUID.randomUUID());
        sector.setTipo("NO_NUMERADO");
        sector.setCupos(1);
        sector.setCuposReservados(0);
        sector.setCuposVendidos(0);
        Long idSector = sectorRepository.saveAndFlush(sector).getId();

        ExecutorService ejecutor = Executors.newFixedThreadPool(6);
        CountDownLatch inicio = new CountDownLatch(1);
        AtomicInteger exitos = new AtomicInteger(0);
        AtomicInteger fallos = new AtomicInteger(0);
        for (int i=0; i<6; i++) {
            String cliente = "cliente-general-" + i;
            ejecutor.execute(() -> {
                try {
                    inicio.await();
                    serviceGeneral.reservar(idSector, cliente, 1);
                    exitos.incrementAndGet();
                } catch (Exception ex) {
                    fallos.incrementAndGet();
                }
            });
        }
        inicio.countDown();
        ejecutor.shutdown();
        assertTrue(ejecutor.awaitTermination(30, TimeUnit.SECONDS));
        assertEquals(1,exitos.get(),"Un unico cliente puede reservar el ultimo cupo");
        assertEquals(5,fallos.get());
        SectorEntity actualizado = sectorRepository.findById(idSector).orElseThrow();
        assertEquals(1,actualizado.getCuposReservados());
        assertEquals(0,actualizado.getCuposVendidos());
    }

    /** Dos confirmaciones distintas no deben vender dos veces una misma reserva general. */
    @Test
    public void testDosConfirmacionesGeneralesNoDuplicanElUltimoCupo() throws InterruptedException {
        SectorEntity sector = new SectorEntity();
        sector.setNombre("General - confirmaciones concurrentes");
        sector.setIdEvento("evento-prueba-" + java.util.UUID.randomUUID());
        sector.setTipo("NO_NUMERADO");
        sector.setCupos(1);
        sector.setCuposReservados(0);
        sector.setCuposVendidos(0);
        Long idSector = sectorRepository.saveAndFlush(sector).getId();

        var reserva = servicioGeneral.reservar(idSector, "cliente-confirmacion", 1);
        Long idReserva = reserva.getId();
        ExecutorService ejecutor = Executors.newFixedThreadPool(2);
        CountDownLatch inicio = new CountDownLatch(1);
        AtomicInteger exitos = new AtomicInteger();
        AtomicInteger rechazos = new AtomicInteger();
        for (int i = 0; i < 2; i++) {
            final Long idTicket = 9000000L + idSector * 2 + i;
            ejecutor.execute(() -> {
                try {
                    inicio.await();
                    servicioGeneral.confirmar(idSector, idReserva, "cliente-confirmacion", 900L, java.util.List.of(idTicket));
                    exitos.incrementAndGet();
                } catch (Exception e) {
                    rechazos.incrementAndGet();
                }
            });
        }
        inicio.countDown();
        ejecutor.shutdown();
        assertTrue(ejecutor.awaitTermination(30, TimeUnit.SECONDS));
        assertEquals(1, exitos.get(), "Una unica confirmacion puede vender la reserva");
        assertEquals(1, rechazos.get());

        SectorEntity finalSector = sectorRepository.findById(idSector).orElseThrow();
        assertEquals(0, finalSector.getCuposReservados());
        assertEquals(1, finalSector.getCuposVendidos());
        assertEquals(1, ventaGeneralRepository.findByIdReservaGeneral(idReserva).size());
    }

    /** Reintentar la misma confirmacion no vuelve a vender ni agrega tickets. */
    @Test
    public void testReintentoConfirmacionGeneralEsIdempotente() {
        SectorEntity sector = new SectorEntity();
        sector.setNombre("General - confirmacion repetida");
        sector.setIdEvento("evento-prueba-" + java.util.UUID.randomUUID());
        sector.setTipo("NO_NUMERADO");
        sector.setCupos(1);
        sector.setCuposReservados(0);
        sector.setCuposVendidos(0);
        Long idSector = sectorRepository.saveAndFlush(sector).getId();
        Long idReserva = servicioGeneral.reservar(idSector, "cliente-idempotencia", 1).getId();
        Long idTicket = 9500000L + idSector;

        servicioGeneral.confirmar(idSector, idReserva, "cliente-idempotencia", 950L, java.util.List.of(idTicket));
        assertDoesNotThrow(() -> servicioGeneral.confirmar(idSector, idReserva, "cliente-idempotencia", 950L, java.util.List.of(idTicket)));
        SectorEntity finalSector = sectorRepository.findById(idSector).orElseThrow();
        assertEquals(0, finalSector.getCuposReservados());
        assertEquals(1, finalSector.getCuposVendidos());
        assertEquals(1, ventaGeneralRepository.findByIdReservaGeneral(idReserva).size());
    }

    @Test
    void testNoDuplicarAsientoFisicoEnPostgres() {
        SectorEntity sector = new SectorEntity();
        sector.setNombre("VIP prueba unicidad");
        sector.setTipo("NUMERADO");

        SectorEntity guardado = sectorRepository.saveAndFlush(sector);

        AsientoEntity primero = new AsientoEntity();
        primero.setSector(guardado);
        primero.setFila("A");
        primero.setColumna(10);
        primero.setEstado("DISPONIBLE");

        asientoRepository.saveAndFlush(primero);

        AsientoEntity duplicado = new AsientoEntity();
        duplicado.setSector(guardado);
        duplicado.setFila(" a ");
        duplicado.setColumna(10);
        duplicado.setEstado("DISPONIBLE");

        assertAll(
                () -> assertThrows(
                        DataIntegrityViolationException.class,
                        () -> asientoRepository.saveAndFlush(duplicado)
                ),
                () -> assertEquals(
                        1L,
                        asientoRepository.countBySector_Id(guardado.getId())
                )
        );
    }

    @Test
    void testPermiteAsientosEnDistintasUbicaciones() {
        SectorEntity sectorA = crearSectorPrueba("VIP A");
        SectorEntity sectorB = crearSectorPrueba("VIP B");

        guardarAsientoPrueba(sectorA, "A", 10);
        guardarAsientoPrueba(sectorA, "A", 11);
        guardarAsientoPrueba(sectorA, "B", 10);
        guardarAsientoPrueba(sectorB, "A", 10);

        assertEquals(3L,
                asientoRepository.countBySector_Id(sectorA.getId()));

        assertEquals(1L,
                asientoRepository.countBySector_Id(sectorB.getId()));
    }
    @Test
    void testCreacionConcurrenteNoDuplicaAsientos() throws Exception {
        SectorEntity sector = crearSectorPrueba("VIP concurrencia");

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CyclicBarrier inicio = new CyclicBarrier(2);

        try {
            Future<Boolean> primero = executor.submit(
                    () -> intentarCrearAsiento(sector, "A", inicio));

            Future<Boolean> segundo = executor.submit(
                    () -> intentarCrearAsiento(sector, " a ", inicio));

            boolean resultadoA = primero.get(20, TimeUnit.SECONDS);
            boolean resultadoB = segundo.get(20, TimeUnit.SECONDS);

            assertNotEquals(resultadoA, resultadoB,
                    "Solo una insercion debe prosperar");

            assertEquals(1L,
                    asientoRepository.countBySector_Id(sector.getId()));
        } finally {
            executor.shutdownNow();
        }
    }
    private SectorEntity crearSectorPrueba(String nombre) {
        SectorEntity sector = new SectorEntity();
        sector.setNombre(nombre);
        sector.setTipo("NUMERADO");

        return sectorRepository.saveAndFlush(sector);
    }

    private AsientoEntity guardarAsientoPrueba(
            SectorEntity sector, String fila, int columna) {

        AsientoEntity asiento = new AsientoEntity();
        asiento.setSector(sector);
        asiento.setFila(fila);
        asiento.setColumna(columna);
        asiento.setEstado("DISPONIBLE");

        return asientoRepository.saveAndFlush(asiento);
    }

    private boolean intentarCrearAsiento(
            SectorEntity sector, String fila,
            CyclicBarrier inicio) throws Exception {

        inicio.await(10, TimeUnit.SECONDS);

        try {
            guardarAsientoPrueba(sector, fila, 10);
            return true;
        } catch (DataIntegrityViolationException e) {
            java.sql.SQLException causa = assertInstanceOf(
                    java.sql.SQLException.class,
                    e.getMostSpecificCause());

            assertEquals("23505", causa.getSQLState());

            return false;
        }
    }
    @Test
    void capacidadAgrupadaConPostgresReal() {
        String evento = java.util.UUID.randomUUID().toString();

        SectorEntity primero = crearSectorPrueba("Platea");
        primero.setIdEvento(evento);
        sectorRepository.saveAndFlush(primero);

        SectorEntity segundo = crearSectorPrueba("VIP");
        segundo.setIdEvento(evento);
        sectorRepository.saveAndFlush(segundo);

        SectorEntity general = crearSectorPrueba("Campo");
        general.setIdEvento(evento);
        general.setTipo("NO_NUMERADO");
        general.setCupos(200);
        sectorRepository.saveAndFlush(general);

        guardarAsientoPrueba(primero, "A", 1);
        guardarAsientoPrueba(primero, "A", 2);

        var internos = reporteSectorLugarService.obtenerSectores(evento);
        var publicos = reporteSectorLugarService.obtenerSectoresPublicos(evento);

        assertEquals(java.util.List.of(2L, 0L, 200L),
                internos.stream()
                        .map(s -> s.getCapacidad())
                        .toList());

        assertEquals(java.util.List.of(2L, 0L, 200L),
                publicos.stream()
                        .map(s -> s.getCapacidad())
                        .toList());
    }


}