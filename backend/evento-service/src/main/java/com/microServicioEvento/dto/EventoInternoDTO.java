package com.microServicioEvento.dto;

/** Proyeccion de lectura exclusiva de la comunicacion interna. */
public record EventoInternoDTO(String id, String nombre, String fechaHora,
                               String estado, String demanda, String organizador) {
}
