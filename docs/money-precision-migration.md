# Importes monetarios exactos

## Alcance y contrato

- Compra y Ticket persisten total y precio como NUMERIC(19,2), Sector hace lo mismo con el precio oficial.
- Los importes pasan de BigDecimal a BigDecimal entre microservicios. El precio del catalogo de Evento tambien conserva los decimales.
- El cliente sigue recibiendo numeros JSON, no cadenas. JavaScript conserva las limitaciones de su tipo number para valores enormes; los calculos y cobros definitivos del servidor no dependen del total calculado por el cliente.
- La aplicacion acepta importes representables exactamente con dos decimales, sin redondear silenciosamente una fraccion de centavo. El precio efectivo de compra debe ser positivo. Un borrador de sector numerado puede seguir sin precio o con cero.
- El total es precio oficial por cantidad, exacto y validado contra el rango de persistencia antes de validar reservas o cobrar.
- Reintegros y reportes conservan el precio unitario guardado. No se modifica la logica de emision historica ni la coordinacion postransaccional (hallazgos separados).
- CompraService usa un flujo comun para bloqueo, idempotencia, validaciones, precio, pago y creacion; las estrategias de reserva/confirmacion conservan sus contratos y recuperacion.

## Esquema existente

Desde B02-23, Flyway ejecuta V1 (esquema base) y V2 (importes decimales)
antes de la validacion de Hibernate. El bloque SQL monetario sigue siendo
atomico e idempotente, con la misma validacion de importes. Consultar
[la estrategia de migraciones](database-schema-pagination.md) para adoptar
bases anteriores con respaldo y consentimiento explicito. Un bloqueo asesor
serializa la migracion entre instancias. Si los datos no son representables,
la inicializacion falla sin modificar los importes ni convertir parcialmente
las columnas del mismo microservicio. Los NULL existentes no se cambian.

La conversion usa la representacion decimal de PostgreSQL (float::text::numeric)
y comprueba que sea exacta a escala 2 antes del ALTER TABLE. No puede recuperar
precision que ya se hubiera perdido antes de la migracion. No modifica los
totales ni precios historicos para cuadrar compras anteriores. Cualquier
inconsistencia historica debe revisarse por separado.

Antes de desplegar en una base con datos:
1. Detener las instancias de Ticket y Lugar y no permitir operaciones desde una version anterior durante la conversion.
2. Realizar y verificar un backup de ambas bases.
3. Actualizar ambas aplicaciones y dejar actuar los scripts. No iniciar versiones antiguas con ddl-auto=update sobre el esquema migrado.
4. Comprobar numeric_precision=19 y numeric_scale=2 en information_schema.columns, conteos y montos preservados.
5. Recrear Evento: las claves de busqueda tienen un nuevo prefijo para no leer DTO serializados con el tipo anterior, que expiran por el TTL existente.

No se introduce una transaccion distribuida entre las dos bases. Si alguna
migracion falla, mantener el servicio afectado detenido, revisar el dato y
reintentar tras resolverlo. La estrategia de migraciones de todo el proyecto se encuentra en
[database-schema-pagination.md](database-schema-pagination.md).

## Pruebas de migracion

Con una instancia PostgreSQL 16 descartable:

```powershell
docker run --rm -d --name ticketya-postgres-money-test -e POSTGRES_PASSWORD=ticketya-money-test -e POSTGRES_DB=ticketya_money_test -p 127.0.0.1:5437:5432 postgres:16-alpine
docker exec ticketya-postgres-money-test pg_isready -U postgres -d ticketya_money_test
mvn -f backend/pom.xml -pl ticket-service -am "-Dtest=ImportesMigracionIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -f backend/lugar-service/pom.xml "-Dtest=ImportesMigracionIT" test
docker stop ticketya-postgres-money-test
```

Cada prueba usa transacciones y rollback en la base aislada: comprueba
conversion de centavos y NULL, idempotencia, escritura exacta de valores
grandes, base vacia y rechazo de valores incompatibles. En Ticket comprueba
ademas que rechazar un precio invalido no deje convertido el total de compra.
