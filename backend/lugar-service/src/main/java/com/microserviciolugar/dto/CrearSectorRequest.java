package com.microserviciolugar.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import lombok.Getter;
import lombok.Setter;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

import java.math.BigDecimal;

/** Only configuration fields are accepted; reservation and sales counters are server-owned. */
@Getter
@Setter
public class CrearSectorRequest {
    private LugarReferencia lugar;
    private String nombre;
    private String tipo;
    private Integer cupos;
    private BigDecimal precio;
    private String idEvento;

    @JsonAnySetter
    public void rechazarPropiedad(String nombre, Object valor) {
        throw new IllegalArgumentException("Propiedad de creacion no permitida");
    }

    @Getter
    @Setter
    public static class LugarReferencia {
        @JsonDeserialize(using = IdLugarDeserializer.class)
        private Long id;

        @JsonAnySetter
        public void rechazarPropiedad(String nombre, Object valor) {
            throw new IllegalArgumentException("Propiedad de referencia no permitida");
        }
    }

    // Accept JSON integer and the existing Postman integer-string representation.
    // Do not let Jackson truncate a fractional number into a different resource ID.
    public static class IdLugarDeserializer extends ValueDeserializer<Long> {
        @Override
        public Long deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.currentToken() == JsonToken.VALUE_NUMBER_INT) {
                return parser.getLongValue();
            }
            if (parser.currentToken() == JsonToken.VALUE_STRING) {
                try {
                    return Long.valueOf(parser.getString());
                } catch (NumberFormatException e) {
                    return context.reportInputMismatch(Long.class, "El ID del lugar debe ser entero");
                }
            }
            return context.reportInputMismatch(Long.class, "El ID del lugar debe ser entero");
        }
    }
}
