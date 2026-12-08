package com.microserviciolugar.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import lombok.Getter;
import lombok.Setter;

/** Explicit input contract: IDs are assigned by persistence, never by the caller. */
@Getter
@Setter
public class CrearLugarRequest {
    private String nombre;
    private String direccion;
    private String ciudad;
    private Double latitud;
    private Double longitud;

    @JsonAnySetter
    public void rechazarPropiedad(String nombre, Object valor) {
        throw new IllegalArgumentException("Propiedad de creacion no permitida");
    }
}
