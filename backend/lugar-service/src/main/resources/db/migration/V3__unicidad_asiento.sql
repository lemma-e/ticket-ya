-- Impedir asientos fisicos duplicados en un mismo sector
-- Mantener la definicion alineada con la migracion manual

CREATE UNIQUE INDEX IF NOT EXISTS ux_asiento_sector_fila_columna
ON asiento (id_sector, UPPER(BTRIM(fila)), columna);
