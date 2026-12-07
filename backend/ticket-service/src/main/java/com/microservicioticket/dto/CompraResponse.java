package com.microservicioticket.dto;

import com.microservicioticket.entity.TicketEntity;
import lombok.AllArgsConstructor;
import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

@Data
@AllArgsConstructor
public class CompraResponse {
    private Long idCompra;
    private String estado;
    private String medioPago;
    private BigDecimal total;
    private List<TicketEntity> tickets;
}
