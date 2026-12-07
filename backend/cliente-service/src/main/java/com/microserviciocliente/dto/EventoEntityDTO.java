package com.microserviciocliente.dto;

import lombok.Data;

import java.math.BigDecimal;

@Data
public class EventoEntityDTO {
    private String id;
    private String nombre;
    private String descripcion;
    private String tipo;
    private String organizador;
    private String fechaHora;
    private Long idLugar;
    private String estado;
    private String demanda;
    private BigDecimal precioDesde;
}
