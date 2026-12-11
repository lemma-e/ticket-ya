import com.ticketya.security.JwtTestKeys;
import com.microserviciocliente.config.SecurityConfig;
import com.microserviciocliente.controller.ClienteController;
import com.microserviciocliente.entity.PreferenciasEntity;
import com.microserviciocliente.repository.PreferenciasRepository;
import com.microserviciocliente.servise.*;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitWebConfig(classes = PreferenciasAuthorizationIT.Config.class)
@TestPropertySource(properties = {
        "ticketya.internal.evento-cliente.key=test-only-internal-key"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PreferenciasAuthorizationIT {

    @org.springframework.test.context.DynamicPropertySource
    static void jwtKeyFiles(org.springframework.test.context.DynamicPropertyRegistry registry) {
        JwtTestKeys.issuerProperties(registry);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({
            SecurityConfig.class,
            ClienteController.class,
            PreferenciasService.class,
            JwtService.class
    })
    static class Config {

        @Bean(destroyMethod = "close")
        MongoClient mongoClient() {
            return MongoClients.create(
                    "mongodb://127.0.0.1:27018/?serverSelectionTimeoutMS=3000");
        }

        @Bean
        MongoTemplate mongoTemplate(MongoClient mongo) {
            return new MongoTemplate(
                    mongo,
                    "ticketya_test_http_" + UUID.randomUUID()
            );
        }

        @Bean
        PreferenciasRepository preferenciasRepository(
                MongoTemplate template) {

            return new MongoRepositoryFactory(template)
                    .getRepository(PreferenciasRepository.class);
        }
    }

    @Autowired
    private WebApplicationContext contexto;

    @Autowired
    private PreferenciasRepository repositorio;

    @Autowired
    private MongoTemplate template;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private ClienteService clienteService;

    @MockitoBean
    private NotificacionService notificacionService;

    @MockitoBean
    private RecomendacionService recomendacionService;

    @MockitoBean
    private LoginService loginService;

    private MockMvc mvc;
    private final ObjectMapper mapper = new JsonMapper();

    @BeforeEach
    void preparar() {
        repositorio.deleteAll();

        mvc = MockMvcBuilders.webAppContextSetup(contexto)
                .addFilters(contexto.getBean(
                        "springSecurityFilterChain", Filter.class))
                .build();
    }

    @AfterAll
    void limpiarBase() {
        template.getDb().drop();
    }

    private PreferenciasEntity preferencia(
            String id, String cliente, String evento) {

        PreferenciasEntity p = new PreferenciasEntity();
        p.setId(id);
        p.setIdCliente(cliente);
        p.setIdEvento(evento);
        return p;
    }

    private ResultActions enviar(
            PreferenciasEntity p,
            String usuario,
            String rol) throws Exception {

        var solicitud = post("/clientes/preferencias")
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(p));

        if (usuario != null) {
            String token = jwtService.generarToken(usuario, rol);

            solicitud.header(
                    HttpHeaders.AUTHORIZATION,
                    "Bearer " + token
            );
        }

        return mvc.perform(solicitud);
    }

    @Test
    void sinTokenDevuelve401() throws Exception {
        enviar(preferencia(null, "cliente-1", "evento-1"),
                null, null)
                .andExpect(status().isUnauthorized());

        assertEquals(0, repositorio.count());
    }

    @Test
    void clientePuedeCrearPreferenciaPropia() throws Exception {
        enviar(preferencia(null, "cliente-1", "evento-1"),
                "cliente-1", "CLIENTE")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.idCliente").value("cliente-1"));

        assertEquals(1, repositorio.count());
        assertEquals(1,
                repositorio.findByIdCliente("cliente-1").size());
    }

    @Test
    void clientePuedeActualizarPreferenciaPropia() throws Exception {
        repositorio.insert(
                preferencia("pref-1", "cliente-1", "evento-1"));

        enviar(preferencia("pref-1", "cliente-1", "evento-2"),
                "cliente-1", "CLIENTE")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("pref-1"))
                .andExpect(jsonPath("$.idEvento").value("evento-2"));

        PreferenciasEntity guardada =
                repositorio.findById("pref-1").orElseThrow();

        assertEquals("cliente-1", guardada.getIdCliente());
        assertEquals("evento-2", guardada.getIdEvento());
        assertEquals(1, repositorio.count());
    }

    @Test
    void clienteNoPuedeGuardarEnNombreDeOtro() throws Exception {
        enviar(preferencia(null, "cliente-2", "evento-1"),
                "cliente-1", "CLIENTE")
                .andExpect(status().isForbidden());

        assertEquals(0, repositorio.count());
    }

    @Test
    void clienteNoPuedeSobrescribirPreferenciaAjena()
            throws Exception {

        PreferenciasEntity original = repositorio.insert(
                preferencia("pref-1", "cliente-1", "evento-1"));

        enviar(preferencia("pref-1", "cliente-2", "evento-2"),
                "cliente-2", "CLIENTE")
                .andExpect(status().isForbidden());

        assertEquals(original,
                repositorio.findById("pref-1").orElseThrow());

        assertEquals(1, repositorio.count());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ORGANIZADOR", "PERSONAL_ACCESO"})
    void otroRolConMismoSubjectNoPuedeCrearNiModificarPreferencias(String rol)
            throws Exception {
        PreferenciasEntity original = repositorio.insert(
                preferencia("pref-1", "cliente-1", "evento-1"));

        enviar(preferencia(null, "cliente-1", "evento-nuevo"),
                "cliente-1", rol)
                .andExpect(status().isForbidden());

        assertEquals(1, repositorio.count());
        assertEquals(original, repositorio.findById("pref-1").orElseThrow());

        enviar(preferencia("pref-1", "cliente-1", "evento-alterado"),
                "cliente-1", rol)
                .andExpect(status().isForbidden());

        assertEquals(1, repositorio.count());
        assertEquals(original, repositorio.findById("pref-1").orElseThrow());
    }

    @Test
    void administradorPuedeGestionarPreferenciasDeUnCliente()
            throws Exception {

        enviar(preferencia("pref-1", "cliente-1", "evento-1"),
                "admin-test", "ADMINISTRADOR")
                .andExpect(status().isCreated());

        enviar(preferencia("pref-1", "cliente-1", "evento-2"),
                "admin-test", "ADMINISTRADOR")
                .andExpect(status().isCreated());

        PreferenciasEntity guardada =
                repositorio.findById("pref-1").orElseThrow();

        assertEquals("cliente-1", guardada.getIdCliente());
        assertEquals("evento-2", guardada.getIdEvento());
        assertEquals(1, repositorio.count());
    }

    @Test
    void administradorNoPuedeReasignarPropietario()
            throws Exception {

        PreferenciasEntity original = repositorio.insert(
                preferencia("pref-1", "cliente-1", "evento-1"));

        enviar(preferencia("pref-1", "cliente-2", "evento-2"),
                "admin-test", "ADMINISTRADOR")
                .andExpect(status().isForbidden());

        assertEquals(original,
                repositorio.findById("pref-1").orElseThrow());

        assertEquals(1, repositorio.count());
    }
}