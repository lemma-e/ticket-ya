import com.microservicioticket.controller.CompraController;
import com.microservicioticket.controller.TicketController;
import com.microservicioticket.dto.CompraRequest;
import com.microservicioticket.dto.CompraResponse;
import com.microservicioticket.service.CompraService;
import com.microservicioticket.service.TicketService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class EmisionCanonicaTest {
    @Mock private CompraService compraService;
    @Mock private TicketService ticketService;
    @InjectMocks private CompraController compraController;
    @InjectMocks private TicketController ticketController;
    private MockMvc mvc;

    @BeforeEach
    void preparar() {
        mvc = MockMvcBuilders.standaloneSetup(compraController, ticketController).build();
    }

    @Test
    void noExisteEmisionParalelaEnTicketService() {
        assertFalse(Arrays.stream(TicketService.class.getDeclaredMethods())
                .anyMatch(m -> m.getName().equals("emitirTicket")),
                "El flujo legado cobra con precio recibido y evita las reglas de CompraService");
    }

    @Test
    void noExisteControladorLegadoSinMapeo() {
        assertFalse(Arrays.stream(TicketController.class.getDeclaredMethods())
                .anyMatch(m -> m.getName().equals("emitir")),
                "Mantener el alias HTTP no requiere conservar el metodo obsoleto");
    }

    @ParameterizedTest
    @CsvSource({
            "/ticket/comprar,CONFIRMADA,201",
            "/ticket/emitir,CONFIRMADA,201",
            "/ticket/comprar,PENDIENTE_CONFIRMACION,202",
            "/ticket/emitir,PENDIENTE_CONFIRMACION,202"
    })
    void ambasRutasMantienenContratoCanonico(String ruta, String estado, int codigo) throws Exception {
        when(compraService.comprar(any(CompraRequest.class)))
                .thenReturn(new CompraResponse(80L, estado, "TARJETA", new BigDecimal("19.99"), List.of()));

        mvc.perform(post(ruta).contentType(MediaType.APPLICATION_JSON).content("""
                {"idCliente":"cliente-1","idEvento":"evento-1","idSector":5,
                 "idsAsientos":[31],"medioPago":"TARJETA","precio":0.01}
                """))
                .andExpect(status().is(codigo))
                .andExpect(jsonPath("$.idCompra").value(80))
                .andExpect(jsonPath("$.estado").value(estado))
                .andExpect(jsonPath("$.total").value(19.99));

        ArgumentCaptor<CompraRequest> captor = ArgumentCaptor.forClass(CompraRequest.class);
        verify(compraService).comprar(captor.capture());
        assertEquals("cliente-1", captor.getValue().getIdCliente());
        assertEquals(List.of(31L), captor.getValue().getIdsAsientos());
        verifyNoInteractions(ticketService);
    }

    @ParameterizedTest
    @CsvSource({
            "/ticket/comprar,400", "/ticket/emitir,400",
            "/ticket/comprar,409", "/ticket/emitir,409",
            "/ticket/comprar,503", "/ticket/emitir,503",
            "/ticket/comprar,502", "/ticket/emitir,502"
    })
    void ambasRutasConservanEstadosDeError(String ruta, int codigo) throws Exception {
        RuntimeException error = switch (codigo) {
            case 400 -> new IllegalArgumentException("Datos invalidos");
            case 409 -> new IllegalStateException("Reserva no valida");
            case 503 -> new ResourceAccessException("Lugar no disponible");
            case 502 -> new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR);
            default -> throw new AssertionError("Codigo de prueba inesperado");
        };
        when(compraService.comprar(any(CompraRequest.class))).thenThrow(error);
        mvc.perform(post(ruta).contentType(MediaType.APPLICATION_JSON).content("""
                {"idCliente":"cliente-1","idEvento":"evento-1","idSector":5,
                 "idsAsientos":[31],"medioPago":"TARJETA"}
                """))
                .andExpect(status().is(codigo));
        verify(compraService).comprar(any(CompraRequest.class));
        verifyNoInteractions(ticketService);
    }
}
