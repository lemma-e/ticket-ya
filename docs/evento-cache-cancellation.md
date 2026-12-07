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

## LB-01: visibilidad de escrituras (Fase 3, Refs #2)

Linea base en 8b23ef9 (2026-12-07): 344/344 pruebas ordinarias y
67/68 de integracion, sin omisiones. En cinco repeticiones aisladas de
EventoCacheVersionRedisIT fallaron cuatro: tres lecturas de la version
anterior y una lectura nula tras guardar PUBLICADO. Versiones efectivas:
Spring Data Redis 4.1.3 y Lettuce 7.5.2.RELEASE.

La guia de migracion de Spring Data Redis 4.x documenta que el escritor
predeterminado puede diferir put, evict y clear con una fabrica reactiva.
La correccion configura immediateWrites mediante un customizer de Spring
Boot, sin reemplazar la configuracion de cache ni modificar sus claves.
Las dos instancias de la prueba usan la autoconfiguracion de cache con
el mismo customizer, un prefijo exclusivo y Redis aislado.

Referencia:
https://docs.spring.io/spring-data/redis/reference/4.1/upgrading.html#redis-cache

La escritura sincrona espera a Redis; no aporta atomicidad distribuida
entre PostgreSQL y Redis. No es una vulnerabilidad OWASP demostrada.

### Evidencia de validacion (2026-12-07)

Entorno local Windows, Java 21.0.10, Maven 3.9.11 y Docker Desktop.
La compilacion mantiene como objetivo Java 17. Se usaron exclusivamente
servicios de prueba aislados y datos sinteticos.

| Suite | http-common | Cliente | Evento | Lugar | Ticket | Gateway | Total |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Ordinaria | 14 | 54 | 40 | 72 | 144 | 20 | 344 |
| Integracion (*IT) | 0 | 25 | 11 | 8 | 25 | 0 | 69 |

- GREEN: diez ejecuciones consecutivas de EventoCacheVersionRedisIT,
  tres pruebas por ejecucion, 30/30 aprobadas. Incluye la prueba nueva de
  TTL, politica de valores nulos y visibilidad de escrituras y borrados.
- Regresion ordinaria: 344/344, sin fallos, errores ni omisiones.
- Regresion de integracion: 69/69, sin fallos, errores ni omisiones.
- Nueva linea base: 413 pruebas distintas aprobadas. Las repeticiones
  dirigidas no se suman nuevamente al total.

El primer intento de regresion ordinaria tuvo un error de configuracion:
LugarMultiInstanciaTest no pudo inicializar el contexto por ausencia de
TICKETYA_INTERNAL_KEY. Tambien se omitieron nueve casos condicionados
por TICKETYA_TEST_DB. Con las variables de prueba configuradas, la suite
completa paso sin omisiones; no se modifico el microservicio Lugar.

Para repetir los IT se conservaron las 13 bases PostgreSQL descartables
anteriores mediante renombrado con sufijo lb01_20261207203049 y se
crearon bases vacias con los nombres esperados por las pruebas. No se
modificaron migraciones ni se ejecutaron cambios sobre las bases de la
aplicacion. Redis y MongoDB se utilizaron en sus contenedores de prueba.

Comandos de integracion (con los servicios y variables de prueba
configurados previamente):

```powershell
& $mvn -f backend/pom.xml clean test --fail-at-end
& $mvn -f backend/pom.xml "-Dtest=*IT" "-Dsurefire.failIfNoSpecifiedTests=false" "-Dticketya.cache-test.port=6380" "-Dticketya.money-test.port=5437" clean test --fail-at-end
```

Resultado: correccion validada mediante pruebas locales. No se demuestra
ausencia de todas las condiciones de carrera ni se garantiza una
transaccion atomica entre PostgreSQL y Redis.
