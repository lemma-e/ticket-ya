CREATE UNIQUE INDEX IF NOT EXISTS uq_ticket_asiento_activo
    ON ticket(id_asiento)
    WHERE id_asiento IS NOT NULL AND estado_devolucion IS DISTINCT FROM 'DEVUELTA';
CREATE UNIQUE INDEX IF NOT EXISTS uq_compra_clave_idempotencia
    ON compra(clave_idempotencia);
CREATE UNIQUE INDEX IF NOT EXISTS uq_aviso_evento_cliente
    ON aviso_cancelacion(id_evento, id_cliente);
CREATE INDEX IF NOT EXISTS ix_ticket_cliente_id
    ON ticket(id_cliente, id DESC);
CREATE INDEX IF NOT EXISTS ix_ticket_devolucion_id
    ON ticket(estado_devolucion, id DESC);
