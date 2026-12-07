package com.microserviciocliente.dto;

import com.microserviciocliente.entity.ClienteEntity;

public record ClienteResponse(
        String id,
        String nombre,
        String email
) {
    public static ClienteResponse desde(ClienteEntity cliente) {
        return cliente == null ? null : new ClienteResponse(
                cliente.getId(),
                cliente.getNombre(),
                cliente.getEmail()
        );
    }
}