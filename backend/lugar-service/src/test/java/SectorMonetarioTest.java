import tools.jackson.databind.json.JsonMapper;
import com.microserviciolugar.entity.SectorEntity;
import com.microserviciolugar.entity.LugarEntity;
import com.microserviciolugar.dto.CrearSectorRequest;
import com.microserviciolugar.repository.LugarRepository;
import com.microserviciolugar.repository.SectorRepository;
import com.microserviciolugar.service.LugarService;
import jakarta.persistence.Column;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SectorMonetarioTest {
    @Mock private SectorRepository sectorRepository;
    @Mock private LugarRepository lugarRepository;
    @InjectMocks private LugarService service;

    private CrearSectorRequest sector(String tipo, String precio) throws Exception {
        // Deserializacion JSON real: el contrato sigue usando un numero.
        return new JsonMapper().readValue(
                "{\"nombre\":\"Sector prueba\",\"tipo\":\"" + tipo
                        + "\",\"cupos\":20,\"idEvento\":\"evento-1\",\"lugar\":{\"id\":41},\"precio\":" + precio + "}",
                CrearSectorRequest.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"NUMERADO", "NO_NUMERADO"})
    void noGuardaPreciosConFraccionesDeCentavo(String tipo) throws Exception {
        CrearSectorRequest sector = sector(tipo, "1.005");

        assertThrows(IllegalArgumentException.class, () -> service.guardarSector(sector));
        verifyNoInteractions(sectorRepository, lugarRepository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"NUMERADO", "NO_NUMERADO"})
    void conservaPrecioValidoConCentavos(String tipo) throws Exception {
        CrearSectorRequest sector = sector(tipo, "19.99");
        LugarEntity lugar = new LugarEntity();
        lugar.setId(41L);
        when(lugarRepository.findById(41L)).thenReturn(Optional.of(lugar));
        when(sectorRepository.save(any(SectorEntity.class))).thenAnswer(i -> i.getArgument(0));

        SectorEntity guardado = service.guardarSector(sector);

        assertEquals(0, new BigDecimal("19.99").compareTo(
                new BigDecimal(guardado.getPrecio().toString())));
        verify(sectorRepository).save(guardado);
        assertSame(lugar, guardado.getLugar());
    }

    @Test
    void precioOficialUsaColumnaDecimal() throws Exception {
        Field campo = SectorEntity.class.getDeclaredField("precio");
        assertEquals(BigDecimal.class, campo.getType());
        Column columna = campo.getAnnotation(Column.class);
        assertNotNull(columna);
        assertEquals(19, columna.precision());
        assertEquals(2, columna.scale());
    }
}
