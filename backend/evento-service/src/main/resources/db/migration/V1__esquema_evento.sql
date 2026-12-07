CREATE TABLE IF NOT EXISTS evento (
    id VARCHAR(64) PRIMARY KEY,
    nombre VARCHAR(255),
    descripcion TEXT,
    tipo VARCHAR(255),
    organizador VARCHAR(255),
    fecha_hora VARCHAR(40),
    id_lugar BIGINT,
    estado VARCHAR(255),
    demanda VARCHAR(255),
    publicacion_avisada BOOLEAN NOT NULL DEFAULT TRUE
);
-- Los eventos historicos no generan avisos retroactivos.
ALTER TABLE evento ADD COLUMN IF NOT EXISTS publicacion_avisada BOOLEAN NOT NULL DEFAULT TRUE;
CREATE TABLE IF NOT EXISTS participantes (
    id VARCHAR(64) PRIMARY KEY,
    nombre VARCHAR(255)
);
CREATE TABLE IF NOT EXISTS participante_evento (
    id VARCHAR(64) PRIMARY KEY,
    id_evento VARCHAR(255),
    id_participante VARCHAR(255)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_participante_evento
    ON participante_evento(id_evento, id_participante);
CREATE TABLE IF NOT EXISTS aviso_cambio_evento (
    id VARCHAR(64) PRIMARY KEY,
    id_evento VARCHAR(64) NOT NULL,
    mensaje VARCHAR(500) NOT NULL,
    entregado BOOLEAN NOT NULL DEFAULT FALSE,
    fecha_creacion TIMESTAMPTZ NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_aviso_cambio_evento_pendiente
    ON aviso_cambio_evento(entregado, fecha_creacion);
CREATE INDEX IF NOT EXISTS ix_evento_estado_fecha_id
    ON evento(estado, fecha_hora, id);
