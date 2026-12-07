package com.microservicioticket.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.io.IOException;
import java.math.BigDecimal;

/** Solo se necesita el precio del contrato interno de Lugar. */
@JsonIgnoreProperties(ignoreUnknown = true)
public class PrecioSectorResponse {
    @JsonDeserialize(using = PrecioNumerico.class)
    private BigDecimal precio;

    public PrecioSectorResponse() { }

    public PrecioSectorResponse(BigDecimal precio) {
        this.precio = precio;
    }

    public BigDecimal getPrecio() {
        return precio;
    }

    // Leer el token decimal directamente, no pasar por Double.
    // Conservar el rechazo anterior de precios que no eran numeros JSON.
    public static class PrecioNumerico extends JsonDeserializer<BigDecimal> {
        @Override
        public BigDecimal deserialize(JsonParser parser, DeserializationContext context)
                throws IOException {
            if (!parser.currentToken().isNumeric()) {
                parser.skipChildren();
                return null;
            }
            return parser.getDecimalValue();
        }
    }
}
