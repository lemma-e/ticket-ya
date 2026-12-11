import com.ticketya.security.JwtTestKeys;
import com.microservicioticket.TicketServiceApplication;
import com.microservicioticket.Repository.TicketRepository;
import com.microservicioticket.service.NotificacionCompraService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = TicketServiceApplication.class, properties = {
        "spring.datasource.url=jdbc:postgresql://127.0.0.1:5439/ticketya_page_ticket_test",
        "spring.datasource.username=postgres",
        "spring.datasource.password=ticketya-schema-test",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.show-sql=false",
        "spring.devtools.restart.enabled=false",
        "ticketya.demo.seed=false",

        "ticketya.internal.evento-ticket.key=test-only-internal-key"
})
@AutoConfigureMockMvc
class PaginacionTicketIT {

    @org.springframework.test.context.DynamicPropertySource
    static void jwtKeyFiles(org.springframework.test.context.DynamicPropertyRegistry registry) {
        JwtTestKeys.publicProperty(registry);
    }

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @MockitoSpyBean private TicketRepository repository;
    @MockitoBean private JwtDecoder jwtDecoder;
    @MockitoBean private NotificacionCompraService notificacionCompraService;

    private final List<Long> propios = new ArrayList<>();
    private Long ajeno;

    @BeforeEach
    void preparar() {
        assertEquals("ticketya_page_ticket_test", jdbc.queryForObject("SELECT current_database()", String.class));
        jdbc.update("DELETE FROM ticket");
        propios.clear();
        for (int i = 0; i < 5; i++) {
            propios.add(insertar("cliente-pagina", i == 0 ? "SIN_SOLICITUD" : "PENDIENTE"));
        }
        ajeno = insertar("otro-cliente", "PENDIENTE");
        token("propietario", "cliente-pagina", "CLIENTE");
        token("ajeno", "otro-cliente", "CLIENTE");
        token("admin", "admin", "ADMINISTRADOR");
        clearInvocations(repository);
    }

    private Long insertar(String cliente, String estado) {
        return jdbc.queryForObject("""
                INSERT INTO ticket(id_cliente,id_evento,precio,usado,estado_devolucion)
                VALUES (?, 'evento-prueba', 10.00, false, ?) RETURNING id
                """, Long.class, cliente, estado);
    }

    private void token(String token, String usuario, String rol) {
        Jwt jwt = Jwt.withTokenValue(token).header("alg", "HS256")
                .claim("sub", usuario).claim("roles", List.of(rol))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).build();
        when(jwtDecoder.decode(token)).thenReturn(jwt);
    }

    @Test
    void paginaDeTicketsPreservaOrdenPropietarioYLimiteEnRepositorio() throws Exception {
        mvc.perform(get("/ticket/clientes/cliente-pagina")
                        .param("pagina", "1").param("tamano", "2")
                        .header("Authorization", "Bearer propietario"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(propios.get(2)))
                .andExpect(jsonPath("$[1].id").value(propios.get(1)))
                .andExpect(jsonPath("$[0].idCliente").value("cliente-pagina"));
        verify(repository, never()).findByIdClienteOrderByIdDesc("cliente-pagina");
    }

    @Test
    void paginaDeDevolucionesAplicaEstadoAntesDelLimite() throws Exception {
        mvc.perform(get("/ticket/devoluciones").param("estado", " pendiente ")
                        .param("pagina", "0").param("tamano", "2")
                        .header("Authorization", "Bearer admin"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(ajeno))
                .andExpect(jsonPath("$[1].id").value(propios.get(4)));
        verify(repository, never()).findByEstadoDevolucionOrderByIdDesc("PENDIENTE");
    }

    @Test
    void sinParametrosConservaArrayCompleto() throws Exception {
        mvc.perform(get("/ticket/clientes/cliente-pagina")
                        .header("Authorization", "Bearer propietario"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(5))
                .andExpect(jsonPath("$[0].id").value(propios.get(4)));
    }

    @ParameterizedTest
    @CsvSource({"-1,2", "0,0", "0,101"})
    void paginacionInvalidaRechazada(String pagina, String tamano) throws Exception {
        mvc.perform(get("/ticket/clientes/cliente-pagina").param("pagina", pagina)
                        .param("tamano", tamano).header("Authorization", "Bearer propietario"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(repository);
    }

    @Test
    void paginacionNoCambiaPermisos() throws Exception {
        mvc.perform(get("/ticket/clientes/cliente-pagina").param("pagina", "0").param("tamano", "2")
                        .header("Authorization", "Bearer ajeno"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/ticket/devoluciones").param("pagina", "0").param("tamano", "2")
                        .header("Authorization", "Bearer propietario"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(repository);
    }
}
