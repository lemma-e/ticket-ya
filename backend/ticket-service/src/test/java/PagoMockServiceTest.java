import java.math.BigDecimal;
import com.microservicioticket.service.PagoMockService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

public class PagoMockServiceTest {

    private PagoMockService pagoMockService;

    @BeforeEach
    public void preparar() {
        pagoMockService = new PagoMockService();
        // Simular las propiedades configurables de Spring
        ReflectionTestUtils.setField(pagoMockService, "pagoAprobado", true);
        ReflectionTestUtils.setField(pagoMockService, "reintegroAprobado", true);
    }

    @Test
    public void testPago_Aprobado() {
        assertTrue(pagoMockService.procesarPago("cliente1", new BigDecimal("15000.00")));
    }

    @Test
    public void testPago_Rechazado() {
        ReflectionTestUtils.setField(pagoMockService, "pagoAprobado", false);
        assertFalse(pagoMockService.procesarPago("cliente1", new BigDecimal("15000.00")));
    }

    @Test
    public void testPago_DatosInvalidos() {
        assertThrows(RuntimeException.class,
                () -> pagoMockService.procesarPago(null, new BigDecimal("15000.00")));
        assertThrows(RuntimeException.class,
                () -> pagoMockService.procesarPago(" ", new BigDecimal("15000.00")));
        assertThrows(RuntimeException.class,
                () -> pagoMockService.procesarPago("cliente1", null));
        assertThrows(RuntimeException.class,
                () -> pagoMockService.procesarPago("cliente1", new BigDecimal("0.00")));
        assertThrows(RuntimeException.class,
                () -> pagoMockService.procesarPago("cliente1", new BigDecimal("-1.00")));
    }

    @Test
    public void testReintegro_Aprobado() {
        assertTrue(pagoMockService.solicitarReintegro(10L, new BigDecimal("15000.00")));
    }

    @Test
    public void testReintegro_Rechazado() {
        ReflectionTestUtils.setField(pagoMockService, "reintegroAprobado", false);
        assertFalse(pagoMockService.solicitarReintegro(10L, new BigDecimal("15000.00")));
    }

    @Test
    public void testReintegro_DatosInvalidos() {
        assertThrows(RuntimeException.class,
                () -> pagoMockService.solicitarReintegro(null, new BigDecimal("15000.00")));
        assertThrows(RuntimeException.class,
                () -> pagoMockService.solicitarReintegro(10L, null));
        assertThrows(RuntimeException.class,
                () -> pagoMockService.solicitarReintegro(10L, new BigDecimal("-1.00")));
    }
    @Test
    void rechazaFraccionesDeCentavoEnPagosYReintegros() {
        assertThrows(RuntimeException.class, () ->
                pagoMockService.procesarPago("cliente1", new BigDecimal("1.005")));
        assertThrows(RuntimeException.class, () ->
                pagoMockService.solicitarReintegro(10L, new BigDecimal("1.005")));
        assertTrue(pagoMockService.solicitarReintegro(10L, new BigDecimal("0.00")));
    }

}
