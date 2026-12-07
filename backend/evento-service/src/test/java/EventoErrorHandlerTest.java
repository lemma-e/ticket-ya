import com.microServicioEvento.controller.EventoController;
import com.microServicioEvento.controller.EventoErrorHandler;
import com.microServicioEvento.dto.BusquedaEventoFiltro;
import com.microServicioEvento.service.EventoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import java.nio.charset.StandardCharsets;
import java.util.NoSuchElementException;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class EventoErrorHandlerTest {

    @Mock
    private EventoService eventoService;

    @InjectMocks
    private EventoController eventoController;

    private MockMvc mvc;

    @BeforeEach
    void configurarMvc() {
        mvc = MockMvcBuilders
                .standaloneSetup(eventoController)
                .setControllerAdvice(new EventoErrorHandler())
                .build();
    }

    @ParameterizedTest
    @EnumSource(value = HttpStatus.class, names = {
            "BAD_REQUEST",
            "INTERNAL_SERVER_ERROR"
    })
    void noExponeDetallesInternosDeLugar(HttpStatus estado)
            throws Exception {

        byte[] cuerpo = "SQLException: detalle interno de prueba"
                .getBytes(StandardCharsets.UTF_8);

        RestClientResponseException error = estado.is4xxClientError()
                ? HttpClientErrorException.create(
                estado, estado.getReasonPhrase(),
                new HttpHeaders(), cuerpo,
                StandardCharsets.UTF_8)
                : HttpServerErrorException.create(
                estado, estado.getReasonPhrase(),
                new HttpHeaders(), cuerpo,
                StandardCharsets.UTF_8);

        when(eventoService.buscarEventos(
                any(BusquedaEventoFiltro.class)))
                .thenThrow(error);

        mvc.perform(get("/evento/buscar")
                        .param("ciudad", "Tandil"))
                .andExpect(status().isBadGateway())
                .andExpect(content().string(
                        "Error consultando Lugar"));
    }

    @Test
    void servicioNoDisponibleConserva503() throws Exception {
        when(eventoService.buscarEventos(
                any(BusquedaEventoFiltro.class)))
                .thenThrow(new ResourceAccessException(
                        "Detalle interno de conexion"));

        mvc.perform(get("/evento/buscar"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().string(
                        "No se pudo consultar MicroServicioLugar"));
    }

    @ParameterizedTest
    @MethodSource("erroresDeDominio")
    void conservaErroresDeDominio(
            RuntimeException error, int estado) throws Exception {

        when(eventoService.buscarEventos(
                any(BusquedaEventoFiltro.class)))
                .thenThrow(error);

        mvc.perform(get("/evento/buscar"))
                .andExpect(status().is(estado))
                .andExpect(content().string(error.getMessage()));
    }

    static Stream<Arguments> erroresDeDominio() {
        return Stream.of(
                Arguments.of(
                        new IllegalArgumentException("Datos invalidos"),
                        400),
                Arguments.of(
                        new SecurityException("Acceso denegado"),
                        403),
                Arguments.of(
                        new NoSuchElementException("Evento no encontrado"),
                        404),
                Arguments.of(
                        new IllegalStateException("Estado incorrecto"),
                        409)
        );
    }
}