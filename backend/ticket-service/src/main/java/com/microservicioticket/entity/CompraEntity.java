package com.microservicioticket.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * Registrar el detalle de una compra aprobada
 * Un pedido puede generar varios tickets
 */
@Data
@Entity
@Table(name = "compra")
public class CompraEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Identifica un pedido aunque se reintente por error de conexion
    // Las compras anteriores quedan con null
    @Column(name = "clave_idempotencia", length = 64, unique = true)
    private String claveIdempotencia;

    @Column(name = "huella_solicitud", length = 64)
    private String huellaSolicitud;

    private String idCliente;
    private String idEvento;
    private Long idSector;
    @Column(name = "id_reserva_general")
    private Long idReservaGeneral;
    private Integer cantidadEntradas;
    @Column(precision = 19, scale = 2)
    private BigDecimal total;
    private String medioPago;
    private String estado;
    private Instant fechaCompra;
    // Solo marcar cuando Cliente confirme que guardo la notificacion
    @Column(name = "notificacion_enviada", nullable = false)
    private boolean notificacionEnviada = false;
}
