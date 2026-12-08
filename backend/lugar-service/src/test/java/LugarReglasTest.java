import java.math.BigDecimal;
import com.microserviciolugar.entity.AsientoEntity;
import com.microserviciolugar.entity.SectorEntity;
import com.microserviciolugar.repository.AsientoRepository;
import com.microserviciolugar.repository.SectorRepository;
import com.microserviciolugar.service.ReservaCuotaService;
import com.microserviciolugar.service.LugarService;
import com.microserviciolugar.exception.ReservaAsientoException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LugarReglasTest {
    @Mock private AsientoRepository asientoRepository;
    @Mock private SectorRepository sectorRepository;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ReservaCuotaService reservaCuotaService;
    @InjectMocks private LugarService lugarService;

    private AsientoEntity asiento(String estado) {
        AsientoEntity a = new AsientoEntity();
        a.setId(11L);
        a.setEstado(estado);
        SectorEntity sector = new SectorEntity();
        sector.setIdEvento("evento-1");
        a.setSector(sector);
        return a;
    }

    @Test
    void reservarAsientoPersisteDiezMinutosEnPostgres() {
        AsientoEntity a = asiento("DISPONIBLE");
        when(asientoRepository.findEventoParaReserva(11L)).thenReturn(Optional.of("evento-1"));
        when(asientoRepository.findByIdWithLugar(11L)).thenReturn(Optional.of(a));
        Instant antes = Instant.now();
        lugarService.reservarAsiento(11L,"cliente-1");
        assertEquals("RESERVADO",a.getEstado());
        assertFalse(a.getReservaHasta().isBefore(antes.plusSeconds(600)));
        var orden = inOrder(asientoRepository, reservaCuotaService);
        orden.verify(asientoRepository).findEventoParaReserva(11L);
        orden.verify(reservaCuotaService).validarNuevaReserva("cliente-1", "evento-1", 1);
        orden.verify(asientoRepository).findByIdWithLugar(11L);
        orden.verify(asientoRepository).save(a);
        verifyNoInteractions(redisTemplate);
    }

    @ParameterizedTest
    @CsvSource({
            "VENDIDO, false, El asiento ya fue vendido",
            "RESERVADO, true, El asiento ya esta reservado",
            "RESERVADO, false, Reserva sin vencimiento registrado",
            "DESCONOCIDO, false, Estado del asiento no valido"
    })
    void rechazaAsientosNoDisponibles(
            String estado, boolean tieneVencimiento, String mensaje) {

        AsientoEntity a = asiento(estado);

        if (tieneVencimiento) {
            a.setReservaHasta(Instant.now().plusSeconds(600));
        }

        when(asientoRepository.findEventoParaReserva(11L)).thenReturn(Optional.of("evento-1"));
        when(asientoRepository.findByIdWithLugar(11L))
                .thenReturn(Optional.of(a));

        ReservaAsientoException error = assertThrows(
                ReservaAsientoException.class,
                () -> lugarService.reservarAsiento(11L, "cliente-1"));

        assertEquals(ReservaAsientoException.Motivo.CONFLICTO,
                error.getMotivo());

        assertEquals(mensaje, error.getMessage());
        assertEquals(estado, a.getEstado());

        verify(asientoRepository, never()).save(any());
        verifyNoInteractions(redisTemplate);
    }

    @Test
    void confirmarMismoTicketDosVecesEsIdempotente() {
        AsientoEntity a = asiento("VENDIDO");
        a.setIdTicketVendido(90L);
        when(asientoRepository.findByIdWithLugar(11L)).thenReturn(Optional.of(a));
        assertDoesNotThrow(() -> lugarService.confirmarVenta(11L,"cliente-1",90L));
        verify(asientoRepository, never()).save(any());
        verifyNoInteractions(redisTemplate);
    }

    @Test
    void noConfirmarOtroTicketParaElMismoAsiento() {
        AsientoEntity a = asiento("VENDIDO");
        a.setIdTicketVendido(90L);
        when(asientoRepository.findByIdWithLugar(11L)).thenReturn(Optional.of(a));
        assertThrows(IllegalStateException.class, () -> lugarService.confirmarVenta(11L,"cliente-1",91L));
        verify(asientoRepository, never()).save(any());
    }

    @Test
    void noConfirmarReservaVencida() {
        AsientoEntity a = asiento("RESERVADO");
        a.setIdClienteReserva("cliente-1");
        a.setReservaHasta(Instant.now().minusSeconds(1));
        when(asientoRepository.findByIdWithLugar(11L)).thenReturn(Optional.of(a));
        assertThrows(RuntimeException.class, () -> lugarService.confirmarVenta(11L,"cliente-1",91L));
        verify(asientoRepository, never()).save(any());
    }

    @Test
    void confirmaVentaYLimpiaReservaEnPostgres() {
        AsientoEntity a = asiento("RESERVADO");
        a.setIdClienteReserva("cliente-1");
        a.setReservaHasta(Instant.now().plusSeconds(600));
        when(asientoRepository.findByIdWithLugar(11L)).thenReturn(Optional.of(a));
        lugarService.confirmarVenta(11L,"cliente-1",91L);
        assertEquals("VENDIDO",a.getEstado());
        assertEquals(91L,a.getIdTicketVendido());
        assertNull(a.getReservaHasta());
        verifyNoInteractions(redisTemplate);
        verify(asientoRepository).save(a);
    }

    @Test
    void devuelvePrecioOficialDelSector() {
        SectorEntity s = new SectorEntity();
        s.setIdEvento("evento-1");
        s.setPrecio(new BigDecimal("12000.00"));
        when(sectorRepository.findById(5L)).thenReturn(Optional.of(s));
        assertEquals(new BigDecimal("12000.00"),lugarService.obtenerPrecioSector(5L,"evento-1"));
    }

    @Test
    void noUsarPrecioDeOtroEvento() {
        SectorEntity s = new SectorEntity();
        s.setIdEvento("evento-1");
        s.setPrecio(new BigDecimal("12000.00"));
        when(sectorRepository.findById(5L)).thenReturn(Optional.of(s));
        assertThrows(IllegalArgumentException.class, () -> lugarService.obtenerPrecioSector(5L,"evento-2"));
    }

    @Test
    void liberarReservaVencidaEnLimpieza() {
        AsientoEntity a = asiento("RESERVADO");
        a.setIdClienteReserva("cliente-1");
        a.setReservaHasta(Instant.now().minusSeconds(10));
        when(asientoRepository.findTop100ByEstadoAndReservaHastaBeforeOrderByReservaHastaAsc(eq("RESERVADO"), any(Instant.class)))
                .thenReturn(List.of(a));
        when(asientoRepository.findByIdWithLugar(11L)).thenReturn(Optional.of(a));
        lugarService.liberarReservasVencidas();
        assertEquals("DISPONIBLE",a.getEstado());
        assertNull(a.getIdClienteReserva());
        verify(asientoRepository).save(a);
        verifyNoInteractions(redisTemplate);
    }

    @Test
    void rechazaAsientoInexistente() {
        when(asientoRepository.findEventoParaReserva(11L))
                .thenReturn(Optional.empty());

        ReservaAsientoException error = assertThrows(
                ReservaAsientoException.class,
                () -> lugarService.reservarAsiento(11L, "cliente-1"));

        assertEquals(ReservaAsientoException.Motivo.NO_ENCONTRADO,
                error.getMotivo());

        verify(asientoRepository, never()).save(any());
        verifyNoInteractions(redisTemplate);
    }

    @Test
    void rechazaClienteInvalido() {
        ReservaAsientoException error = assertThrows(
                ReservaAsientoException.class,
                () -> lugarService.reservarAsiento(11L, " "));

        assertEquals(ReservaAsientoException.Motivo.SOLICITUD_INVALIDA,
                error.getMotivo());

        verifyNoInteractions(asientoRepository, redisTemplate);
    }

    @Test
    void validarReservaNoUtilizaBloqueoPesimista() {
        when(asientoRepository.findById(11L))
                .thenReturn(Optional.empty());

        assertThrows(RuntimeException.class,
                () -> lugarService.validarReserva(
                        11L, "cliente-1", 1L, "evento-1"));

        verify(asientoRepository).findById(11L);
        verify(asientoRepository, never()).findByIdWithLugar(anyLong());
        verifyNoInteractions(redisTemplate);
    }
}
