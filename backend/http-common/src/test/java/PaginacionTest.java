import com.ticketya.http.Paginacion;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PaginacionTest {
    @Test
    void conservaCompatibilidadSinParametros() {
        assertNull(Paginacion.opcional(null, null));
    }

    @Test
    void validaParejaYLimites() {
        assertThrows(IllegalArgumentException.class, () -> Paginacion.opcional(0, null));
        assertThrows(IllegalArgumentException.class, () -> Paginacion.opcional(null, 20));
        assertThrows(IllegalArgumentException.class, () -> new Paginacion(-1, 2));
        assertThrows(IllegalArgumentException.class, () -> new Paginacion(0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Paginacion(0, 101));
        assertThrows(IllegalArgumentException.class, () -> new Paginacion(Integer.MAX_VALUE, 2));
        assertEquals(0, new Paginacion(0, 100).desplazamiento());
        assertEquals(200, new Paginacion(2, 100).desplazamiento());
    }
}
