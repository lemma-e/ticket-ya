import com.microserviciolugar.entity.AsientoEntity;
import com.microserviciolugar.entity.SectorEntity;
import com.microserviciolugar.repository.AsientoRepository;
import com.microserviciolugar.service.ReservaCuotaService;
import com.microserviciolugar.service.LugarService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ReservaPostgresTest {
    private static final long ID = 31L;
    private static final long SECTOR = 5L;
    private static final String CLIENTE = "cliente-1";
    private static final String EVENTO = "evento-1";
    private static final String CLAVE = "reserva:asiento:" + ID;

    @Mock private AsientoRepository asientoRepository;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> operaciones;
    @Mock private ReservaCuotaService reservaCuotaService;
    @InjectMocks private LugarService service;

    private AsientoEntity asiento;

    @BeforeEach
    void preparar() {
        SectorEntity sector = new SectorEntity();
        sector.setId(SECTOR);
        sector.setIdEvento(EVENTO);
        sector.setTipo("NUMERADO");
        asiento = new AsientoEntity();
        asiento.setId(ID);
        asiento.setSector(sector);
        asiento.setEstado("RESERVADO");
        asiento.setIdClienteReserva(CLIENTE);
        asiento.setReservaHasta(Instant.now().plusSeconds(500));
        // Compatible con la consulta normal y con la variante con bloqueo.
        lenient().when(asientoRepository.findById(ID)).thenReturn(Optional.of(asiento));
        lenient().when(asientoRepository.findByIdWithLugar(ID)).thenReturn(Optional.of(asiento));
        lenient().when(redisTemplate.opsForValue()).thenReturn(operaciones);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"cliente-antiguo"})
    void postgresVigentePrevaleceSiRedisNoCoincide(String clienteRedis) {
        lenient().when(operaciones.get(CLAVE)).thenReturn(clienteRedis);
        assertDoesNotThrow(() -> service.validarReserva(ID, CLIENTE, SECTOR, EVENTO));
        verifyNoInteractions(redisTemplate);
    }

    @Test
    void validarNoDependeDeRedisDisponible() {
        lenient().when(operaciones.get(CLAVE))
                .thenThrow(new RedisConnectionFailureException("Redis no disponible"));
        assertDoesNotThrow(() -> service.validarReserva(ID, CLIENTE, SECTOR, EVENTO));
        verifyNoInteractions(redisTemplate);
    }

    @Test
    void reservarNoDependeDeRedisDisponible() {
        asiento.setEstado("DISPONIBLE");
        asiento.setIdClienteReserva(null);
        asiento.setReservaHasta(null);
        lenient().doThrow(new RedisConnectionFailureException("Redis no disponible"))
                .when(operaciones).set(CLAVE, CLIENTE, 10, TimeUnit.MINUTES);
        when(asientoRepository.findEventoParaReserva(ID)).thenReturn(Optional.of(EVENTO));
        Instant inicio = Instant.now();
        assertDoesNotThrow(() -> service.reservarAsiento(ID, CLIENTE));
        assertAll(
                () -> assertEquals("RESERVADO", asiento.getEstado()),
                () -> assertEquals(CLIENTE, asiento.getIdClienteReserva()),
                () -> assertFalse(asiento.getReservaHasta().isBefore(inicio.plusSeconds(600))),
                () -> verify(asientoRepository).save(asiento),
                () -> verifyNoInteractions(redisTemplate));
    }

    @Test
    void confirmarNoDependeDeRedisDisponible() {
        redisFallaAlEliminar();
        assertDoesNotThrow(() -> service.confirmarVenta(ID, CLIENTE, 91L));
        assertAll(
                () -> assertEquals("VENDIDO", asiento.getEstado()),
                () -> assertEquals(91L, asiento.getIdTicketVendido()),
                () -> assertNull(asiento.getReservaHasta()),
                () -> verify(asientoRepository).save(asiento),
                () -> verifyNoInteractions(redisTemplate));
    }

    @Test
    void cancelarNoDependeDeRedisDisponible() {
        redisFallaAlEliminar();
        assertDoesNotThrow(() -> service.cancelarReserva(ID, CLIENTE));
        verificarLiberacion();
    }

    @Test
    void limpiezaNoDependeDeRedisDisponible() {
        asiento.setReservaHasta(Instant.now().minusSeconds(1));
        when(asientoRepository.findTop100ByEstadoAndReservaHastaBeforeOrderByReservaHastaAsc(
                eq("RESERVADO"), any(Instant.class))).thenReturn(List.of(asiento));
        redisFallaAlEliminar();
        assertDoesNotThrow(service::liberarReservasVencidas);
        verificarLiberacion();
    }

    private void redisFallaAlEliminar() {
        lenient().when(redisTemplate.delete(CLAVE))
                .thenThrow(new RedisConnectionFailureException("Redis no disponible"));
    }

    private void verificarLiberacion() {
        assertAll(
                () -> assertEquals("DISPONIBLE", asiento.getEstado()),
                () -> assertNull(asiento.getReservaHasta()),
                () -> assertNull(asiento.getIdClienteReserva()),
                () -> verify(asientoRepository).save(asiento),
                () -> verifyNoInteractions(redisTemplate));
    }

    @Test
    void redisNoAutorizaReservaAjena() {
        asiento.setIdClienteReserva("otro-cliente");
        lenient().when(operaciones.get(CLAVE)).thenReturn(CLIENTE);
        assertThrows(RuntimeException.class, () -> service.validarReserva(ID, CLIENTE, SECTOR, EVENTO));
        verifyNoInteractions(redisTemplate);
        verify(asientoRepository, never()).save(any());
    }

    @Test
    void redisNoAutorizaReservaVencida() {
        asiento.setReservaHasta(Instant.now().minusSeconds(1));
        lenient().when(operaciones.get(CLAVE)).thenReturn(CLIENTE);
        assertThrows(RuntimeException.class, () -> service.validarReserva(ID, CLIENTE, SECTOR, EVENTO));
        verifyNoInteractions(redisTemplate);
        verify(asientoRepository, never()).save(any());
    }

    @Test
    void redisNoAutorizaReservaDeOtroEvento() {
        lenient().when(operaciones.get(CLAVE)).thenReturn(CLIENTE);
        assertThrows(RuntimeException.class, () -> service.validarReserva(ID, CLIENTE, SECTOR, "otro-evento"));
        verifyNoInteractions(redisTemplate);
        verify(asientoRepository, never()).save(any());
    }
}
