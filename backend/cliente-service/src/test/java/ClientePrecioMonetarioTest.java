import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microserviciocliente.dto.EventoEntityDTO;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class ClientePrecioMonetarioTest {
    @Test
    void conservaCentavosAlRecibirYReenviarPrecioDeEvento() throws Exception {
        ObjectMapper mapper = new ObjectMapper()
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        BigDecimal esperado = new BigDecimal("9007199254740992.01");

        EventoEntityDTO evento = mapper.readValue(
                "{\"id\":\"evento-1\",\"precioDesde\":9007199254740992.01}",
                EventoEntityDTO.class);

        assertEquals(0, esperado.compareTo(new BigDecimal(evento.getPrecioDesde().toString())));
        JsonNode precio = mapper.readTree(mapper.writeValueAsString(evento)).get("precioDesde");
        assertTrue(precio.isNumber());
        assertEquals(0, esperado.compareTo(precio.decimalValue()));
    }
}
