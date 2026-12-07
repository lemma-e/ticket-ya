package com.microserviciolugar.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;

import java.io.IOException;

@Data
public class ReservaAsientoRequest {

    @NotNull
    @Positive
    @JsonDeserialize(using = IdAsientoDeserializer.class)
    private Long idAsiento;

    @NotBlank
    private String idCliente;

    public static class IdAsientoDeserializer
            extends JsonDeserializer<Long> {

        @Override
        public Long deserialize(
                JsonParser parser,
                DeserializationContext context) throws IOException {

            if (parser.currentToken() == JsonToken.VALUE_NUMBER_INT) {
                return parser.getLongValue();
            }

            if (parser.currentToken() == JsonToken.VALUE_STRING) {
                try {
                    return Long.valueOf(parser.getText());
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