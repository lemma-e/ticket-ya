package com.microserviciocliente.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ClienteRegistroRequest(
        String id,
        String nombre,
        String email,
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        String password
) {}