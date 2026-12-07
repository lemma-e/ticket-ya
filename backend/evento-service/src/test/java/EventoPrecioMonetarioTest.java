import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.microServicioEvento.dto.BusquedaEventoFiltro;
import com.microServicioEvento.dto.EventoBusquedaDTO;
import com.microServicioEvento.entity.EventoEntity;
import com.microServicioEvento.repository.EventoParticipanteRepositoy;
import com.microServicioEvento.repository.EventoRepository;
import com.microServicioEvento.repository.ParticipanteRepository;
import com.microServicioEvento.service.EventoBusquedaService;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.List;

import static org.hamcrest.Matchers.endsWith;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class EventoPrecioMonetarioTest {
    @Test
    void conservaPrecioDecimalYOrdenamientoEnElCatalogo() throws Exception {
        EventoRepository repository = mock(EventoRepository.class);
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer http = MockRestServiceServer.bindTo(restTemplate).build();

        when(repository.findAll(any(Specification.class)))
                .thenReturn(List.of(evento("a"), evento("b"), evento("c")));

        http.expect(requestTo(endsWith("/lugares/interno/eventos/precios-minimos")))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        "{\"a\":99999999999999.99,\"b\":99999999999999.98}", MediaType.APPLICATION_JSON));

        EventoBusquedaService service = new EventoBusquedaService(repository,
                mock(EventoParticipanteRepositoy.class), mock(ParticipanteRepository.class), restTemplate);
        BusquedaEventoFiltro filtro = new BusquedaEventoFiltro();
        filtro.setOrdenarPor("precio");

        List<EventoBusquedaDTO> resultado = service.buscarEventos(filtro);
        http.verify();

        assertEquals(List.of("b", "a", "c"),
                resultado.stream().map(EventoBusquedaDTO::getId).toList());
        assertEquals(new BigDecimal("99999999999999.98"), resultado.get(0).getPrecioDesde());
        assertEquals(new BigDecimal("99999999999999.99"), resultado.get(1).getPrecioDesde());
        assertNull(resultado.get(2).getPrecioDesde());
        ObjectMapper mapper = new JsonMapper();
        assertTrue(mapper.readTree(mapper.writeValueAsString(resultado.get(0)))
                .get("precioDesde").isNumber());
    }

    private EventoEntity evento(String id) {
        EventoEntity e = new EventoEntity();
        e.setId(id);
        e.setEstado("PUBLICADO");
        e.setFechaHora("2030-01-01T20:00:00");
        return e;
    }
}
