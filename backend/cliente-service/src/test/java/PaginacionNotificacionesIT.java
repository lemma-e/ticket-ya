import com.ticketya.security.JwtTestKeys;
import com.microserviciocliente.ClienteServiceApplication;
import com.microserviciocliente.repository.NotificacionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

@SpringBootTest(classes = ClienteServiceApplication.class, properties = {
        "spring.datasource.url=jdbc:postgresql://127.0.0.1:5439/ticketya_page_cliente_test",
        "spring.datasource.username=postgres",
        "spring.datasource.password=ticketya-schema-test",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.devtools.restart.enabled=false",
        "ticketya.demo.seed=false",
        "ticketya.notificaciones.email.habilitado=false",
        "spring.mongodb.uri=mongodb://127.0.0.1:27099/ticketya_schema_test?serverSelectionTimeoutMS=1000",

        "ticketya.internal.evento-cliente.key=test-only-internal-key"
})
@AutoConfigureMockMvc
class PaginacionNotificacionesIT {

    @org.springframework.test.context.DynamicPropertySource
    static void jwtKeyFiles(org.springframework.test.context.DynamicPropertyRegistry registry) {
        JwtTestKeys.issuerProperties(registry);
    }

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @MockitoSpyBean private NotificacionRepository repository;
    @MockitoBean private JwtDecoder jwtDecoder;

    private final List<Long> ids = new ArrayList<>();

    @BeforeEach
    void preparar() {
        assertEquals("ticketya_page_cliente_test", jdbc.queryForObject("SELECT current_database()", String.class));
        jdbc.update("DELETE FROM notificacion_cliente");
        ids.clear();
        for (int i = 0; i < 5; i++) {
            ids.add(jdbc.queryForObject("""
                    INSERT INTO notificacion_cliente(id_cliente,id_evento,tipo,referencia,mensaje,
                    estado_email,intentos_email,fecha_creacion)
                    VALUES ('cliente-pagina','evento','COMPRA',?,'aviso','ENVIADO',0,
                    TIMESTAMPTZ '2030-01-01 00:00:00+00') RETURNING id
                    """, Long.class, "compra-" + i));
        }
        jdbc.update("""
                INSERT INTO notificacion_cliente(id_cliente,id_evento,tipo,referencia,mensaje,
                estado_email,intentos_email,fecha_creacion)
                VALUES ('otro-cliente','evento','COMPRA','otro','aviso','ENVIADO',0,
                TIMESTAMPTZ '2030-02-01 00:00:00+00')
                """);
        when(jwtDecoder.decode("propietario")).thenReturn(jwt("propietario", "cliente-pagina"));
        when(jwtDecoder.decode("ajeno")).thenReturn(jwt("ajeno", "otro-cliente"));
        clearInvocations(repository);
    }

    private Jwt jwt(String token, String usuario) {
        return Jwt.withTokenValue(token).header("alg", "HS256")
                .claim("sub", usuario).claim("roles", List.of("CLIENTE"))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).build();
    }

    @Test
    void paginaEstableCuandoFechaCoincideYNoCargaListaCompleta() throws Exception {
        mvc.perform(get("/clientes/cliente-pagina/notificaciones")
                        .param("pagina", "1").param("tamano", "2")
                        .header("Authorization", "Bearer propietario"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(ids.get(2)))
                .andExpect(jsonPath("$[1].id").value(ids.get(1)));
        verify(repository, never()).findByIdClienteOrderByFechaCreacionDesc("cliente-pagina");
    }

    @Test
    void sinPaginacionConservaListaCompleta() throws Exception {
        mvc.perform(get("/clientes/cliente-pagina/notificaciones")
                        .header("Authorization", "Bearer propietario"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(5));
    }

    @Test
    void tamanoInvalidoYClienteAjenoNoAccedenARepositorio() throws Exception {
        mvc.perform(get("/clientes/cliente-pagina/notificaciones").param("pagina", "0").param("tamano", "101")
                        .header("Authorization", "Bearer propietario"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/clientes/cliente-pagina/notificaciones").param("pagina", "0").param("tamano", "2")
                        .header("Authorization", "Bearer ajeno"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(repository);
    }
}
