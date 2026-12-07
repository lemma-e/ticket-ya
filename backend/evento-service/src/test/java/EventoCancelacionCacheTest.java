import java.math.BigDecimal;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import com.microServicioEvento.dto.BusquedaEventoFiltro;
import com.microServicioEvento.entity.EventoEntity;
import com.microServicioEvento.repository.CambioAvisoRepository;
import com.microServicioEvento.repository.EventoParticipanteRepositoy;
import com.microServicioEvento.repository.EventoRepository;
import com.microServicioEvento.repository.ParticipanteRepository;
import com.microServicioEvento.service.EventoBusquedaService;
import com.microServicioEvento.service.EventoService;
import com.microServicioEvento.service.EventoCacheVersion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringJUnitConfig(EventoCancelacionCacheTest.Config.class)
class EventoCancelacionCacheTest {
    private static final String ID = "evento-cache";
    private static final String ADMIN = "admin-1";
    private static final List<String> ESTADOS = List.of("PUBLICADO", "AGOTADO");
    private static final String BLOQUEO = "/ticket/interno/eventos/" + ID + "/bloquear-ventas";
    private static final String REINTEGROS = "/ticket/interno/eventos/" + ID + "/procesar-cancelacion";
    private static final String PRECIOS = "/lugares/interno/eventos/precios-minimos";

    @Autowired private EventoService service;
    @Autowired private EventoRepository repository;
    @Autowired private RestTemplate restTemplate;
    @Autowired private CacheManager cacheManager;
    @Autowired private EventoCacheVersion eventoCacheVersion;

    private final AtomicReference<String> estado = new AtomicReference<>();
    private final BusquedaEventoFiltro filtro = new BusquedaEventoFiltro();

    @BeforeEach
    void preparar() {
        reset(repository, restTemplate);
        cacheManager.getCacheNames().forEach(nombre -> cacheManager.getCache(nombre).clear());
        estado.set("PUBLICADO");

        when(repository.findById(ID)).thenAnswer(inv -> Optional.of(evento(estado.get())));
        when(repository.save(any(EventoEntity.class))).thenAnswer(inv -> {
            EventoEntity guardado = inv.getArgument(0);
            estado.set(guardado.getEstado());
            return evento(estado.get());
        });
        when(repository.findByEstadoIn(ESTADOS)).thenAnswer(inv -> publicados());
        when(repository.findAll(any(Specification.class))).thenAnswer(inv -> publicados());
        when(restTemplate.exchange(endsWith(PRECIOS), eq(HttpMethod.POST),
                eq(new HttpEntity<>(List.of(ID))),
                eq(new ParameterizedTypeReference<Map<String, BigDecimal>>() { })))
                .thenReturn(ResponseEntity.ok(Map.of(ID, new BigDecimal("100.00"))));
    }

    // Cada consulta recibe una copia independiente, como una lectura de PostgreSQL.
    private EventoEntity evento(String estadoActual) {
        EventoEntity e = new EventoEntity();
        e.setId(ID);
        e.setNombre("Recital");
        e.setEstado(estadoActual);
        e.setFechaHora("2030-01-01T20:00:00");
        e.setIdLugar(1L);
        return e;
    }

    private List<EventoEntity> publicados() {
        String actual = estado.get();
        return ESTADOS.contains(actual) ? List.of(evento(actual)) : List.of();
    }

    private void configurarReintegros(boolean fallo) {
        if (fallo) {
            when(restTemplate.postForObject(contains(REINTEGROS), isNull(), eq(Map.class)))
                    .thenThrow(new ResourceAccessException("Ticket no responde"));
        } else {
            when(restTemplate.postForObject(contains(REINTEGROS), isNull(), eq(Map.class)))
                    .thenReturn(Map.of("pendientes", 0));
        }
    }

    private void cargarAmbasCaches() {
        assertEquals(1, service.buscarEventosPublicados().size());
        assertEquals(1, service.buscarEventos(filtro).size());
    }

    private void comprobarAmbasVacias() {
        assertAll(
                () -> assertTrue(service.buscarEventosPublicados().isEmpty(), "Catalogo stale"),
                () -> assertTrue(service.buscarEventos(filtro).isEmpty(), "Busqueda stale"));
    }

    private static void esperar(CountDownLatch latch) throws InterruptedException {
        assertTrue(latch.await(10, TimeUnit.SECONDS), "Timeout coordinando la prueba");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void consultasDuranteBloqueoNoDejanEventoCanceladoEnCache(boolean falloReintegro)
            throws Exception {
        cargarAmbasCaches();
        CountDownLatch iniciado = new CountDownLatch(1);
        CountDownLatch continuar = new CountDownLatch(1);

        when(restTemplate.postForEntity(endsWith(BLOQUEO), isNull(), eq(String.class)))
                .thenAnswer(inv -> {
                    iniciado.countDown();
                    esperar(continuar);
                    return ResponseEntity.ok("ok");
                });
        configurarReintegros(falloReintegro);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<EventoEntity> cancelacion =
                    executor.submit(() -> service.cancelarEvento(ID, ADMIN));
            esperar(iniciado);
            // Aun no se guardo CANCELADO: es legal leer el evento publicado.
            cargarAmbasCaches();
            continuar.countDown();

            if (falloReintegro) {
                ExecutionException error = assertThrows(ExecutionException.class,
                        () -> cancelacion.get(10, TimeUnit.SECONDS));
                assertInstanceOf(IllegalStateException.class, error.getCause());
            } else {
                assertEquals("CANCELADO", cancelacion.get(10, TimeUnit.SECONDS).getEstado());
            }

            assertEquals("CANCELADO", estado.get());
            comprobarAmbasVacias();
        } finally {
            continuar.countDown();
            executor.shutdownNow();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void lecturaIniciadaAntesDeCancelarNoRepueblaCacheVigente(boolean catalogo)
            throws Exception {
        CountDownLatch iniciado = new CountDownLatch(1);
        CountDownLatch continuar = new CountDownLatch(1);

        org.mockito.stubbing.Answer<List<EventoEntity>> lecturaLenta = inv -> {
            List<EventoEntity> snapshot = publicados();
            if (!snapshot.isEmpty()) {
                iniciado.countDown();
                esperar(continuar);
            }
            return snapshot;
        };

        if (catalogo) {
            when(repository.findByEstadoIn(ESTADOS)).thenAnswer(lecturaLenta);
        } else {
            when(repository.findAll(any(Specification.class))).thenAnswer(lecturaLenta);
        }

        when(restTemplate.postForEntity(endsWith(BLOQUEO), isNull(), eq(String.class)))
                .thenReturn(ResponseEntity.ok("ok"));
        configurarReintegros(false);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> lectura = executor.submit(() -> cantidad(catalogo));
            esperar(iniciado);

            assertEquals("CANCELADO", service.cancelarEvento(ID, ADMIN).getEstado());
            assertEquals("CANCELADO", estado.get());

            continuar.countDown();
            // Permitimos que esa consulta anterior termine con su snapshot viejo.
            assertEquals(1, lectura.get(10, TimeUnit.SECONDS));
            // Una nueva consulta ya no debe consumir el resultado anterior.
            assertEquals(0, cantidad(catalogo));
        } finally {
            continuar.countDown();
            executor.shutdownNow();
        }
    }

    private int cantidad(boolean catalogo) {
        return catalogo ? service.buscarEventosPublicados().size()
                : service.buscarEventos(filtro).size();
    }

    @Test
    void bloqueoFallidoNoCancelaNiProcesaReintegros() {
        cargarAmbasCaches();
        when(restTemplate.postForEntity(endsWith(BLOQUEO), isNull(), eq(String.class)))
                .thenThrow(new ResourceAccessException("Ticket caido"));

        assertThrows(IllegalStateException.class, () -> service.cancelarEvento(ID, ADMIN));
        assertEquals("PUBLICADO", estado.get());
        verify(repository, never()).save(any());
        verify(restTemplate, never()).postForObject(contains(REINTEGROS), isNull(), eq(Map.class));
        cargarAmbasCaches();
    }

    @Test
    void reintentarCancelacionInvalidaCachesAnteriores() {
        cargarAmbasCaches();
        // Simula una cancelacion persistida cuya cache no fue invalidada.
        estado.set("CANCELADO");
        when(restTemplate.postForEntity(endsWith(BLOQUEO), isNull(), eq(String.class)))
                .thenReturn(ResponseEntity.ok("ok"));
        configurarReintegros(false);

        service.reintentarCancelacion(ID, ADMIN);

        comprobarAmbasVacias();
        verify(repository, never()).save(any());
    }

    @Test
    void guardadoFallidoNoCambiaVersionNiProcesaReintegros() {
        cargarAmbasCaches();
        String anterior = eventoCacheVersion.actual();
        when(restTemplate.postForEntity(endsWith(BLOQUEO), isNull(), eq(String.class)))
                .thenReturn(ResponseEntity.ok("ok"));
        doThrow(new org.springframework.dao.DataIntegrityViolationException("Error de persistencia"))
                .when(repository).save(any(EventoEntity.class));

        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> service.cancelarEvento(ID, ADMIN));

        assertEquals("PUBLICADO", estado.get());
        assertEquals(anterior, eventoCacheVersion.actual());
        verify(restTemplate, never()).postForObject(contains(REINTEGROS), isNull(), eq(Map.class));
        cargarAmbasCaches();
    }

    @Test
    void reintentoConTicketCaidoIgualmenteInvalidaCache() {
        cargarAmbasCaches();
        estado.set("CANCELADO");
        when(restTemplate.postForEntity(endsWith(BLOQUEO), isNull(), eq(String.class)))
                .thenThrow(new ResourceAccessException("Ticket caido"));

        assertThrows(IllegalStateException.class, () -> service.reintentarCancelacion(ID, ADMIN));

        comprobarAmbasVacias();
        verify(repository, never()).save(any());
        verify(restTemplate, never()).postForObject(contains(REINTEGROS), isNull(), eq(Map.class));
    }

    @Configuration
    @EnableCaching
    static class Config {
        @Bean EventoService service() { return new EventoService(); }
        @Bean EventoRepository eventoRepository() { return mock(EventoRepository.class); }
        @Bean CambioAvisoRepository cambioAvisoRepository() { return mock(CambioAvisoRepository.class); }
        @Bean EventoParticipanteRepositoy eventoParticipanteRepositoy() {
            return mock(EventoParticipanteRepositoy.class);
        }
        @Bean ParticipanteRepository participanteRepository() { return mock(ParticipanteRepository.class); }
        @Bean RestTemplate restTemplate() { return mock(RestTemplate.class); }
        @Bean EventoCacheVersion eventoCacheVersion(CacheManager cacheManager) {
            return new EventoCacheVersion(cacheManager);
        }
        @Bean CacheManager cacheManager() {
            return new ConcurrentMapCacheManager("catalogo-eventos", "busqueda-eventos", "version-eventos");
        }
        @Bean EventoBusquedaService eventoBusquedaService(
                EventoRepository repository, EventoParticipanteRepositoy relaciones,
                ParticipanteRepository participantes, RestTemplate restTemplate) {
            return new EventoBusquedaService(repository, relaciones, participantes, restTemplate);
        }
    }
}
