import java.math.BigDecimal;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import com.microServicioEvento.dto.BusquedaEventoFiltro;
import com.microServicioEvento.dto.EventoBusquedaDTO;
import com.microServicioEvento.entity.EventoEntity;
import com.microServicioEvento.entity.EventoParticipanteEntity;
import com.microServicioEvento.entity.ParticipanteEntity;
import com.microServicioEvento.repository.EventoRepository;
import com.microServicioEvento.repository.EventoParticipanteRepositoy;
import com.microServicioEvento.repository.ParticipanteRepository;
import com.microServicioEvento.service.EventoService;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.web.client.RestTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.util.ReflectionTestUtils;
import com.microServicioEvento.service.EventoBusquedaService;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EventoConsultasTest {

    @Mock private EventoRepository eventoRepository;
    @Mock private EventoParticipanteRepositoy eventoParticipanteRepository;
    @Mock private ParticipanteRepository participanteRepository;
    @Mock private RestTemplate restTemplate;

    @InjectMocks
    private EventoService eventoService;

    @Test
    void consultaParticipantesEnLotePreservandoOrden() {
        ParticipanteEntity p1 = new ParticipanteEntity("p1", "Artista 1");
        ParticipanteEntity p2 = new ParticipanteEntity("p2", "Artista 2");

        when(eventoRepository.findById("e1"))
                .thenReturn(Optional.of(evento("e1")));

        when(eventoParticipanteRepository.findByIdEvento("e1"))
                .thenReturn(List.of(
                        new EventoParticipanteEntity("r1", "e1", "p2"),
                        new EventoParticipanteEntity("r2", "e1", "p1"),
                        new EventoParticipanteEntity("r3", "e1", "p3")
                ));

        // Compatibilidad temporal con la implementacion anterior
        lenient().when(participanteRepository.findAllById(
                        List.of("p2", "p1", "p3")))
                .thenReturn(List.of(p1, p2));

        assertEquals(List.of(p2, p1),
                eventoService.participantesDelEvento("e1", null));

        verify(participanteRepository)
                .findAllById(List.of("p2", "p1", "p3"));

        verify(participanteRepository, never())
                .findById(anyString());
    }

    @Test
    void eventoSinParticipantesNoRealizaConsultasAdicionales() {
        when(eventoRepository.findById("e1"))
                .thenReturn(Optional.of(evento("e1")));

        when(eventoParticipanteRepository.findByIdEvento("e1"))
                .thenReturn(List.of());

        assertTrue(eventoService.participantesDelEvento("e1", null).isEmpty());

        verifyNoInteractions(participanteRepository);
    }

    @Test
    void conservaOrdenamientoPorPrecio() {
        BusquedaEventoFiltro filtro = new BusquedaEventoFiltro();
        filtro.setOrdenarPor("precio");

        when(eventoRepository.findAll(any(Specification.class)))
                .thenReturn(List.of(
                        evento("e1"), evento("e2"), evento("e3")));

        when(restTemplate.exchange(anyString(),
                eq(HttpMethod.POST), eq(new HttpEntity<>(List.of("e1", "e2", "e3"))),
                eq(new ParameterizedTypeReference<Map<String, BigDecimal>>() { })))
                .thenReturn(ResponseEntity.ok(Map.of(
                        "e1", new BigDecimal("20.00"), "e2", new BigDecimal("10.00"))));

        List<EventoBusquedaDTO> resultado =
                eventoService.buscarEventos(filtro);

        assertEquals(List.of("e2", "e1", "e3"),
                resultado.stream()
                        .map(EventoBusquedaDTO::getId)
                        .toList());

        assertEquals(new BigDecimal("10.00"),
                resultado.get(0).getPrecioDesde());

        assertNull(resultado.get(2).getPrecioDesde());
    }

    @Test
    void conservaValidacionDeOrdenamiento() {
        BusquedaEventoFiltro filtro = new BusquedaEventoFiltro();
        filtro.setOrdenarPor("invalido");

        assertThrows(IllegalArgumentException.class,
                () -> eventoService.buscarEventos(filtro));

        verifyNoInteractions(eventoRepository, restTemplate);
    }

    @Test
    void ciudadSinCoincidenciasDevuelveListaVacia() {
        BusquedaEventoFiltro filtro = new BusquedaEventoFiltro();
        filtro.setCiudad("Tandil");

        when(restTemplate.getForObject(
                any(URI.class), eq(Long[].class)))
                .thenReturn(new Long[0]);

        assertTrue(eventoService.buscarEventos(filtro).isEmpty());

        verifyNoInteractions(eventoRepository);
    }

    @BeforeEach
    void configurarBusqueda() {
        ReflectionTestUtils.setField(
                eventoService,
                "eventoBusquedaService",
                new EventoBusquedaService(
                        eventoRepository,
                        eventoParticipanteRepository,
                        participanteRepository,
                        restTemplate));
    }

    private EventoEntity evento(String id) {
        EventoEntity evento = new EventoEntity();
        evento.setId(id);
        evento.setNombre("Evento " + id);
        evento.setEstado("PUBLICADO");
        evento.setFechaHora("2030-01-01T20:00:00");
        return evento;
    }
}