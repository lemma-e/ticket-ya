import java.math.BigDecimal;
import com.microserviciolugar.dto.ReporteSectorLugarDTO;
import com.microserviciolugar.dto.SectorPublicoDTO;
import com.microserviciolugar.entity.LugarEntity;
import com.microserviciolugar.entity.SectorEntity;
import com.microserviciolugar.repository.AsientoRepository;
import com.microserviciolugar.repository.SectorRepository;
import com.microserviciolugar.service.ReporteSectorLugarService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ReporteSectorLugarServiceTest {
    @Mock private SectorRepository sectorRepository;
    @Mock private AsientoRepository asientoRepository;

    @Test
    void capacidadNumeradaCuentaAsientosYGeneralUsaCupos() {
        SectorEntity numerado = new SectorEntity();
        numerado.setId(1L);
        numerado.setNombre("Platea");
        numerado.setTipo("NUMERADO");
        numerado.setCupos(50);

        SectorEntity general = new SectorEntity();
        general.setId(2L);
        general.setNombre("Campo");
        general.setTipo("NO_NUMERADO");
        general.setCupos(200);

        when(sectorRepository.findByIdEvento("evento-1")).thenReturn(
                new java.util.ArrayList<>(List.of(general, numerado)));
        when(asientoRepository.contarAsientosPorSector(List.of(1L)))
                .thenReturn(List.of(capacidad(1L, 8L)));

        ReporteSectorLugarService service = new ReporteSectorLugarService(
                sectorRepository, asientoRepository);
        List<ReporteSectorLugarDTO> resultado = service.obtenerSectores("evento-1");

        assertEquals(2, resultado.size());
        assertEquals(1L, resultado.get(0).getIdSector());
        assertEquals(8L, resultado.get(0).getCapacidad());
        assertEquals(200L, resultado.get(1).getCapacidad());
        verify(asientoRepository)
                .contarAsientosPorSector(List.of(1L));
        verifyNoMoreInteractions(asientoRepository);
    }

    @Test
    void eventoSinSectoresDevuelveListaVacia() {
        when(sectorRepository.findByIdEvento("evento-vacio")).thenReturn(new java.util.ArrayList<>());
        ReporteSectorLugarService service = new ReporteSectorLugarService(
                sectorRepository, asientoRepository);
        assertTrue(service.obtenerSectores("evento-vacio").isEmpty());
    }
    @Test
    void sectoresPublicosDevuelvenPrecioLugarYCapacidad() {
        LugarEntity lugar = new LugarEntity();
        lugar.setId(7L);

        SectorEntity numerado = new SectorEntity();
        numerado.setId(10L);
        numerado.setLugar(lugar);
        numerado.setIdEvento("evento-1");
        numerado.setNombre("Platea Norte");
        numerado.setTipo("NUMERADO");
        numerado.setPrecio(new BigDecimal("15000.00"));

        SectorEntity general = new SectorEntity();
        general.setId(11L);
        general.setLugar(lugar);
        general.setIdEvento("evento-1");
        general.setNombre("Campo");
        general.setTipo("NO_NUMERADO");
        general.setCupos(300);
        general.setPrecio(new BigDecimal("9000.00"));

        when(sectorRepository.findByIdEvento("evento-1")).thenReturn(
                new java.util.ArrayList<>(List.of(general, numerado)));
        when(asientoRepository.contarAsientosPorSector(List.of(10L)))
                .thenReturn(List.of(capacidad(10L, 40L)));

        ReporteSectorLugarService service = new ReporteSectorLugarService(
                sectorRepository, asientoRepository);
        List<SectorPublicoDTO> resultado = service.obtenerSectoresPublicos("evento-1");

        assertEquals(2, resultado.size());
        assertEquals(10L, resultado.get(0).getIdSector());
        assertEquals(7L, resultado.get(0).getIdLugar());
        assertEquals("evento-1", resultado.get(0).getIdEvento());
        assertEquals(new BigDecimal("15000.00"), resultado.get(0).getPrecio());
        assertEquals(40L, resultado.get(0).getCapacidad());
        assertEquals(300L, resultado.get(1).getCapacidad());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void evitaConteosIndividualesPorSector(boolean publico) {
        SectorEntity primero = new SectorEntity();
        primero.setId(1L);
        primero.setNombre("Platea");
        primero.setTipo("NUMERADO");

        SectorEntity segundo = new SectorEntity();
        segundo.setId(2L);
        segundo.setNombre("VIP");
        segundo.setTipo("NUMERADO");

        SectorEntity general = new SectorEntity();
        general.setId(3L);
        general.setNombre("Campo");
        general.setTipo("NO_NUMERADO");
        general.setCupos(200);

        when(sectorRepository.findByIdEvento("evento-1"))
                .thenReturn(new ArrayList<>(
                        List.of(general, segundo, primero)));

        ReporteSectorLugarService service =
                new ReporteSectorLugarService(
                        sectorRepository, asientoRepository);

        if (publico) {
            assertEquals(3,
                    service.obtenerSectoresPublicos("evento-1").size());
        } else {
            assertEquals(3,
                    service.obtenerSectores("evento-1").size());
        }

        verify(asientoRepository, never())
                .countBySector_Id(anyLong());
        verify(asientoRepository)
                .contarAsientosPorSector(List.of(1L, 2L));
    }

    private AsientoRepository.CapacidadSector capacidad(
            Long idSector, Long cantidad) {

        return new AsientoRepository.CapacidadSector() {

            @Override
            public Long getIdSector() {
                return idSector;
            }

            @Override
            public Long getCapacidad() {
                return cantidad;
            }
        };
    }

}
