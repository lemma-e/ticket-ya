package com.microservicioticket.dto;

/** Datos del evento necesarios para mostrar el historial de una entrada propia. */
public record TicketEventoDTO(String id, String nombre, String fechaHora, String estado) {
}
