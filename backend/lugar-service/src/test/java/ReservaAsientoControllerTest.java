import com.microserviciolugar.controller.LugarController;
import com.microserviciolugar.entity.AsientoEntity;
import com.microserviciolugar.service.LugarService;
import com.microserviciolugar.exception.ReservaAsientoException;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class ReservaAsientoControllerTest {

    @Mock
    private LugarService lugarService;

    @InjectMocks
    private LugarController controller;

    private MockMvc mvc;

    @BeforeEach
    void configurar() {
        mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "\"1\""})
    void conservaReservaValida(String id) throws Exception {
        AsientoEntity asiento = new AsientoEntity();
        asiento.setId(1L);
        asiento.setEstado("RESERVADO");

        when(lugarService.reservarAsiento(1L, "cliente-1"))
                .thenReturn(asiento);

        mvc.perform(post("/lugares/reservar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idAsiento\":" + id +
                                ",\"idCliente\":\"cliente-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.estado").value("RESERVADO"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"idCliente\":\"cliente-1\"}",
            "{\"idAsiento\":1,\"idCliente\":\" \"}",
            "{\"idAsiento\":\"abc\",\"idCliente\":\"cliente-1\"}",
            "{\"idAsiento\":1.5,\"idCliente\":\"cliente-1\"}"
    })
    void solicitudInvalidaDevuelve400(String json)
            throws Exception {

        mvc.perform(post("/lugares/reservar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(lugarService);
    }

    @Test
    void falloDeInfraestructuraNoEsConflicto()
            throws Exception {

        when(lugarService.reservarAsiento(1L, "cliente-1"))
                .thenThrow(new DataAccessResourceFailureException(
                        "Detalle interno de PostgreSQL"));

        mvc.perform(post("/lugares/reservar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "idAsiento": 1,
                                    "idCliente": "cliente-1"
                                }
                                """))
                .andExpect(status().isInternalServerError())
                .andExpect(content().string(
                        "No se pudo reservar el asiento"));
    }

    @ParameterizedTest
    @CsvSource({
            "CONFLICTO, 409, El asiento ya fue vendido",
            "CONFLICTO, 409, El asiento ya esta reservado",
            "NO_ENCONTRADO, 404, Asiento no encontrado"
    })
    void conservaErroresDeNegocio(
            ReservaAsientoException.Motivo motivo,
            int estado,
            String mensaje) throws Exception {

        when(lugarService.reservarAsiento(1L, "cliente-1"))
                .thenThrow(new ReservaAsientoException(motivo, mensaje));

        mvc.perform(post("/lugares/reservar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"idAsiento":1,"idCliente":"cliente-1"}
                            """))
                .andExpect(status().is(estado))
                .andExpect(content().string(mensaje));
    }
}