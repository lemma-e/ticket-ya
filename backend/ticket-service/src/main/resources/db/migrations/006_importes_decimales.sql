-- Conversion de importes existentes sin redondear datos historicos.
-- Un unico bloque transaccional: cualquier incompatibilidad aborta todo.
-- Si no existen las tablas, Hibernate las crea luego con NUMERIC(19,2).
DO $migration$
DECLARE
    campo record;
    tipo text;
    precision_actual integer;
    escala_actual integer;
    invalidos boolean;
BEGIN
    PERFORM set_config('lock_timeout', '10s', true);
    PERFORM set_config('extra_float_digits', '3', true);
    PERFORM pg_advisory_xact_lock(hashtext('ticketya_importes_decimales_v1')::bigint);

    FOR campo IN
        SELECT * FROM (VALUES ('compra', 'total'), ('ticket', 'precio')) AS columnas(tabla, columna)
    LOOP
        SELECT data_type, numeric_precision, numeric_scale
        INTO tipo, precision_actual, escala_actual
        FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = campo.tabla AND column_name = campo.columna;

        IF NOT FOUND THEN
            CONTINUE;
        END IF;
        IF tipo = 'numeric' AND precision_actual = 19 AND escala_actual = 2 THEN
            CONTINUE;
        END IF;
        IF tipo NOT IN ('double precision', 'real', 'numeric') THEN
            RAISE EXCEPTION 'Tipo inesperado para %.%: %', campo.tabla, campo.columna, tipo;
        END IF;

        EXECUTE format('LOCK TABLE public.%I IN ACCESS EXCLUSIVE MODE', campo.tabla);
        EXECUTE format(
            'SELECT EXISTS (SELECT 1 FROM public.%I WHERE %I IS NOT NULL AND CASE
                WHEN %I::text IN (''NaN'', ''Infinity'', ''-Infinity'') THEN true
                ELSE %I::text::numeric <> round(%I::text::numeric, 2)
                     OR abs(%I::text::numeric) >= 100000000000000000
             END)',
            campo.tabla, campo.columna, campo.columna,
            campo.columna, campo.columna, campo.columna)
        INTO invalidos;

        IF invalidos THEN
            RAISE EXCEPTION 'Importes incompatibles con NUMERIC(19,2) en %.%. Revisar sin redondear datos.',
                campo.tabla, campo.columna;
        END IF;

        -- La representacion decimal de los floats se valida antes de convertir.
        EXECUTE format(
            'ALTER TABLE public.%I ALTER COLUMN %I TYPE NUMERIC(19,2) USING %I::text::numeric',
            campo.tabla, campo.columna, campo.columna);
    END LOOP;
END;
$migration$;
