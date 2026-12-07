# Evento: cache durante cancelaciones

El catalogo y la busqueda utilizan una version compartida en la cache Redis
`version-eventos`. Cada clave de consulta incorpora esta version. La busqueda
se cachea en EventoService, no tambien en EventoBusquedaService.

Al cancelar, primero se bloquean las ventas y se guarda CANCELADO. En el flujo
actual, la llamada al repositorio finaliza su transaccion antes de avanzar la
version. Luego se procesan los reintegros. Si estos fallan, las nuevas lecturas
siguen usando la version actualizada. El reintento tambien avanza la version
para recuperar una invalidacion pendiente.

Las consultas iniciadas antes del cambio de version pueden terminar con su
snapshot anterior. No pueden repoblar las claves que usan las consultas
posteriores; las entradas antiguas expiran con el TTL existente de cinco
minutos. Si desaparece la clave de version, se genera un UUID nuevo de forma
atomica con putIfAbsent, sin reutilizar claves antiguas.

## Alcance

No se introduce una transaccion distribuida entre PostgreSQL y Redis. Si Redis
falla al avanzar la version tras guardar CANCELADO, se informa la cancelacion
persistida y la necesidad de llamar a reintentar-cancelacion. Los reintegros
quedan pendientes hasta recuperar la cache y reintentar. Las comprobaciones
de estado para compras siguen usando la consulta de detalle sin cache.
El TTL limita la vida de las entradas antiguas; no reemplaza el reintento.

Las demas operaciones conservan sus invalidaciones existentes. No se modifica
el contrato HTTP ni la logica de reintegros.

## Pruebas

Las pruebas unitarias utilizan un CacheManager en memoria y coordinan lecturas
concurrentes con latches, sin depender de sleeps.

La prueba EventoCacheVersionRedisIT usa dos conexiones independientes y un
prefijo exclusivo por caso. Se ejecuta explicitamente contra Redis local de
pruebas (no utiliza la instancia de la aplicacion):

```powershell
docker run --rm -d --name ticketya-redis-cache-test -p 127.0.0.1:6380:6379 redis:7-alpine
mvn -f backend/pom.xml -pl evento-service -am "-Dtest=EventoCacheVersionRedisIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
docker stop ticketya-redis-cache-test
```

Se puede configurar otro puerto con -Dticketya.cache-test.port.
