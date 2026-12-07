import com.microserviciocliente.controller.ClienteController;
import com.microserviciocliente.entity.ClienteEntity;
import com.microserviciocliente.servise.ClienteService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class ClienteContratoTest {

    @Mock
    private ClienteService clienteService;

    @InjectMocks
    private ClienteController controller;

    private MockMvc mvc;

    private static final String RESPUESTA = """
            {
                "id": "c1",
                "nombre": "Ana",
                "email": "ana@example.test"
            }
            """;

    @BeforeEach
    void configurar() {
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    private ClienteEntity cliente() {
        return new ClienteEntity(
                "c1", "Ana", "ana@example.test",
                "hash-interno", "clave-interna");
    }

    @Test
    void registroConservaJsonSinExponerCredenciales() throws Exception {
        when(clienteService.save(any(ClienteEntity.class)))
                .thenReturn(cliente());

        mvc.perform(post("/clientes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "nombre": "Ana",
                                    "email": "ana@example.test",
                                    "password": "clave-prueba",
                                    "passwordHash": "hash-falsificado"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(content().json(RESPUESTA, true));

        ArgumentCaptor<ClienteEntity> captor =
                ArgumentCaptor.forClass(ClienteEntity.class);

        verify(clienteService).save(captor.capture());

        ClienteEntity recibido = captor.getValue();

        assertNull(recibido.getId());
        assertNull(recibido.getPasswordHash());
        assertEquals("clave-prueba", recibido.getPassword());
        assertEquals("Ana", recibido.getNombre());
        assertEquals("ana@example.test", recibido.getEmail());
    }

    @Test
    void rechazaIdProporcionadoPorCliente() throws Exception {
        mvc.perform(post("/clientes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "id": "cliente-ajeno",
                                    "nombre": "Ana"
                                }
                                """))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(clienteService);
    }

    @Test
    void registroInvalidoConserva400() throws Exception {
        when(clienteService.save(any(ClienteEntity.class)))
                .thenThrow(new IllegalArgumentException("Clave invalida"));

        mvc.perform(post("/clientes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"password": "123"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void consultaYActualizacionConservanJsonPublico() throws Exception {
        when(clienteService.findById("c1")).thenReturn(cliente());

        when(clienteService.actualizarEmail("c1", "ana@example.test"))
                .thenReturn(cliente());

        mvc.perform(get("/clientes/c1"))
                .andExpect(status().isOk())
                .andExpect(content().json(RESPUESTA, true));

        mvc.perform(patch("/clientes/c1/email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "ana@example.test"}
                                """))
                .andExpect(status().isOk())
                .andExpect(content().json(RESPUESTA, true));
    }

    @Test
    void clienteInexistenteConserva404() throws Exception {
        mvc.perform(get("/clientes/c404"))
                .andExpect(status().isNotFound());
    }
}