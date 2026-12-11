import com.ticketya.security.JwtTestKeys;
import com.microServicioEvento.EventoServiceApplication;
import com.microServicioEvento.repository.EventoRepository;
import com.microServicioEvento.service.NotificacionEventoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.cache.CacheManager;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = EventoServiceApplication.class, properties = {
        "spring.datasource.url=jdbc:postgresql://127.0.0.1:5439/ticketya_page_evento_test",
        "spring.datasource.username=postgres",
        "spring.datasource.password=ticketya-schema-test",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.devtools.restart.enabled=false",
        "spring.cache.type=simple",
        "ticketya.demo.seed=false",

        "ticketya.internal.ticket-evento.key=test-only-internal-key"
})
@AutoConfigureMockMvc
class PaginacionEventosIT {

    @org.springframework.test.context.DynamicPropertySource
    static void jwtKeyFiles(org.springframework.test.context.DynamicPropertyRegistry registry) {
        JwtTestKeys.publicProperty(registry);
    }

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CacheManager cacheManager;
    @MockitoSpyBean private EventoRepository repository;
    @MockitoBean private RestTemplate restTemplate;
    @MockitoBean private NotificacionEventoService notificacionEventoService;

    @BeforeEach
    void preparar() {
        assertEquals("ticketya_page_evento_test", jdbc.queryForObject("SELECT current_database()", String.class));
        jdbc.update("DELETE FROM evento");
        for (int i = 1; i <= 5; i++) {
            insertar("e" + i, "2030-01-0" + i + "T20:00:00", "PUBLICADO");
        }
        insertar("oculto", "2029-12-31T20:00:00", "BORRADOR");
        cacheManager.getCacheNames().forEach(nombre -> cacheManager.getCache(nombre).clear());
        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class),
                eq(new ParameterizedTypeReference<Map<String, BigDecimal>>() {})))
                .thenReturn(ResponseEntity.ok(Map.of(
                        "e1", new BigDecimal("50.00"), "e2", new BigDecimal("40.00"),
                        "e3", new BigDecimal("30.00"), "e4", new BigDecimal("20.00"),
                        "e5", new BigDecimal("10.00"))));
        clearInvocations(repository);
    }

    private void insertar(String id, String fecha, String estado) {
        jdbc.update("""
                INSERT INTO evento(id,nombre,fecha_hora,estado,publicacion_avisada)
                VALUES (?, ?, ?, ?, true)
                """, id, "evento " + id, fecha, estado);
    }

    @Test
    void fechaPaginaEnPostgresYConsultaPrecioSoloParaLaPagina() throws Exception {
        mvc.perform(get("/evento/buscar").param("ordenarPor", "fecha")
                        .param("pagina", "1").param("tamano", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value("e3"))
                .andExpect(jsonPath("$[1].id").value("e4"));
        verify(repository).findAll(any(Specification.class), any(Pageable.class));
        verify(repository, never()).findAll(any(Specification.class));
        verify(restTemplate).exchange(anyString(), eq(HttpMethod.POST),
                eq(new HttpEntity<>(List.of("e3", "e4"))),
                eq(new ParameterizedTypeReference<Map<String, BigDecimal>>() {}));
    }

    @Test
    void precioSeOrdenaGlobalmenteAntesDePaginar() throws Exception {
        mvc.perform(get("/evento/buscar").param("ordenarPor", "precio")
                        .param("pagina", "0").param("tamano", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value("e5"))
                .andExpect(jsonPath("$[1].id").value("e4"));
    }

    @Test
    void paginasDiferentesNoCompartenClaveDeCache() throws Exception {
        mvc.perform(get("/evento/buscar").param("pagina", "0").param("tamano", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value("e1"));
        mvc.perform(get("/evento/buscar").param("pagina", "1").param("tamano", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value("e3"));
    }

    @Test
    void sinParametrosConservaLaListaCompletaSinBorradores() throws Exception {
        mvc.perform(get("/evento/buscar"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(5))
                .andExpect(jsonPath("$[0].id").value("e1"));
    }
    @Test
    void parametrosInvalidosYFueraDeRangoNoConsultanDatos() throws Exception {
        mvc.perform(get("/evento/buscar").param("pagina", "0")).andExpect(status().isBadRequest());
        mvc.perform(get("/evento/buscar").param("pagina", "-1").param("tamano", "2"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/evento/buscar").param("pagina", "2147483647").param("tamano", "2"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(repository, restTemplate);
    }

    @Test
    void paginaFueraDeResultadosEsArrayVacio() throws Exception {
        mvc.perform(get("/evento/buscar").param("pagina", "10").param("tamano", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        verifyNoInteractions(restTemplate);
    }
}
