import com.microserviciocliente.entity.PreferenciasEntity;
import com.microserviciocliente.repository.PreferenciasRepository;
import com.microserviciocliente.servise.PreferenciasService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.FindAndReplaceOptions;
import org.springframework.data.mongodb.core.query.Query;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PreferenciasServiceTest {
    @Mock private PreferenciasRepository preferenciasRepository;
    @InjectMocks private PreferenciasService preferenciasService;
    @Mock
    private MongoTemplate mongoTemplate;

    @Test
    void guardarPreferenciaGeneraUuid() {
        PreferenciasEntity pref = new PreferenciasEntity();
        pref.setIdCliente("cliente-1");
        pref.setIdEvento("evento-1");

        when(preferenciasRepository.insert(pref)).thenReturn(pref);

        assertSame(pref, preferenciasService.savePreferencia(pref));
        assertNotNull(pref.getId());
        assertDoesNotThrow(() -> UUID.fromString(pref.getId()));

        verify(preferenciasRepository).insert(pref);
        verifyNoMoreInteractions(preferenciasRepository);
        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void guardarPreferenciaConservaIdExistente() {
        PreferenciasEntity pref = new PreferenciasEntity();
        pref.setId("preferencia-123");
        pref.setIdCliente("cliente-1");

        when(mongoTemplate.findAndReplace(
                any(Query.class),
                any(PreferenciasEntity.class),
                any(FindAndReplaceOptions.class)
        )).thenReturn(pref);

        PreferenciasEntity resultado =
                preferenciasService.savePreferencia(pref);

        assertEquals("preferencia-123", resultado.getId());

        ArgumentCaptor<Query> filtro =
                ArgumentCaptor.forClass(Query.class);

        ArgumentCaptor<PreferenciasEntity> reemplazo =
                ArgumentCaptor.forClass(PreferenciasEntity.class);

        ArgumentCaptor<FindAndReplaceOptions> opciones =
                ArgumentCaptor.forClass(FindAndReplaceOptions.class);

        verify(mongoTemplate).findAndReplace(
                filtro.capture(),
                reemplazo.capture(),
                opciones.capture()
        );

        assertEquals("preferencia-123",
                filtro.getValue().getQueryObject().getString("id"));

        assertEquals("cliente-1",
                filtro.getValue().getQueryObject().getString("idCliente"));

        assertNull(reemplazo.getValue().getId());
        assertEquals("cliente-1", reemplazo.getValue().getIdCliente());
        assertTrue(opciones.getValue().isUpsert());
        assertTrue(opciones.getValue().isReturnNew());

        verifyNoInteractions(preferenciasRepository);
    }

    @Test
    void consultarPreferenciasDelCliente() {
        PreferenciasEntity pref = new PreferenciasEntity();
        pref.setIdCliente("cliente-1");
        when(preferenciasRepository.findByIdCliente("cliente-1")).thenReturn(List.of(pref));
        assertEquals(1, preferenciasService.findByidCliente("cliente-1").size());
        verify(preferenciasRepository).findByIdCliente("cliente-1");
    }
}
