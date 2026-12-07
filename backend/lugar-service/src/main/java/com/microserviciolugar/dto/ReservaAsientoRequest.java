package com.microserviciolugar.dto;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;

@Data
public class ReservaAsientoRequest {

    @NotNull
    @Positive
    @JsonDeserialize(using = IdAsientoDeserializer.class)
    private Long idAsiento;

    @NotBlank
    private String idCliente;

    public static class IdAsientoDeserializer
            extends ValueDeserializer<Long> {

        @Override
        public Long deserialize(
                JsonParser parser,
                DeserializationContext context) {

            if (parser.currentToken() == JsonToken.VALUE_NUMBER_INT) {
                return parser.getLongValue();
            }

            if (parser.currentToken() == JsonToken.VALUE_STRING) {
                try {
                    return Long.valueOf(parser.getString());
                } catch (NumberFormatException e) {
                    return context.reportInputMismatch(
                            Long.class, "idAsiento debe ser un entero");
                }
            }

            return context.reportInputMismatch(
                    Long.class, "idAsiento debe ser un entero");
        }
    }
}