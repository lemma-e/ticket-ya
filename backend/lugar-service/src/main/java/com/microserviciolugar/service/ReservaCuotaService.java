package com.microserviciolugar.service;

import com.microserviciolugar.exception.ReservaAsientoException;
import com.microserviciolugar.exception.ReservaCuotaNoDisponibleException;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static com.microserviciolugar.exception.ReservaAsientoException.Motivo.CONFLICTO;

/** Shared admission policy for numbered and general inventory. */
@Service
public class ReservaCuotaService {

    private final EntityManager entityManager;
    private final int maxEntradas;

    public ReservaCuotaService(EntityManager entityManager,
                               @Value("${ticketya.reservas.max-entradas:4}") int maxEntradas) {
        if (maxEntradas < 1) {
            throw new IllegalArgumentException("El limite de reservas debe ser positivo");
        }
        this.entityManager = entityManager;
        this.maxEntradas = maxEntradas;
    }

    /**
     * The calling transaction must keep the lock until its inventory write commits.
     * Both reservation types acquire this lock before locking their inventory row.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void validarNuevaReserva(String idCliente, String idEvento, int cantidad) {
        if (idEvento == null || idEvento.isBlank()) {
            throw new ReservaAsientoException(CONFLICTO, "El sector no tiene un evento asignado");
        }
        if (idCliente == null || idCliente.isBlank() || cantidad <= 0) {
            throw new IllegalArgumentException("Datos de la reserva no validos");
        }
        if (cantidad > maxEntradas) {
            throw limiteExcedido();
        }

        long activas;
        try {
            // Length-prefix the client to make the tuple unambiguous.
            // Hash collisions only serialize unrelated keys; counting uses exact IDs.
            String clave = "ticketya|reserva|cuota|" + idCliente.length() + ":" + idCliente + idEvento;
            String aislamiento = (String) entityManager.createNativeQuery("""
                    SELECT current_setting('transaction_isolation')
                    FROM pg_advisory_xact_lock(hashtextextended(CAST(:clave AS text), 0))
                    """)
                    .setParameter("clave", clave)
                    .getSingleResult();

            if (!"read committed".equals(aislamiento)) {
                // A repeatable-read snapshot could predate the previous reservation commit.
                throw new IllegalStateException("La cuota requiere READ COMMITTED");
            }

            // Separate statement AFTER obtaining the lock: observe the preceding commit.
            Number total = (Number) entityManager.createNativeQuery("""
                    SELECT (SELECT count(*) FROM asiento a JOIN sector s ON s.id = a.id_sector
                            WHERE s.id_evento = :evento AND a.cliente_reserva = :cliente
                            AND a.estado = 'RESERVADO' AND a.reserva_hasta > statement_timestamp())
                         + (SELECT coalesce(sum(r.cantidad), 0) FROM reserva_general r
                            JOIN sector s ON s.id = r.id_sector WHERE s.id_evento = :evento
                            AND r.id_cliente = :cliente AND r.estado = 'RESERVADA'
                            AND r.reserva_hasta > statement_timestamp())
                    """)
                    .setParameter("evento", idEvento)
                    .setParameter("cliente", idCliente)
                    .getSingleResult();
            activas = total.longValue();
        } catch (RuntimeException e) {
            throw new ReservaCuotaNoDisponibleException(e);
        }

        // Subtraction avoids overflow even when the stored aggregate is very large.
        if (activas < 0 || activas > (long) maxEntradas - cantidad) {
            throw limiteExcedido();
        }
    }

    private ReservaAsientoException limiteExcedido() {
        return new ReservaAsientoException(CONFLICTO, "Limite de reservas activas por cliente y evento alcanzado");
    }
}
