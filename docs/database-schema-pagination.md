# Esquemas reproducibles y consultas paginadas

## B02-23: migraciones

Cliente, Evento, Lugar y Ticket mantienen migraciones SQL propias en
`src/main/resources/db/migration/V*__*.sql`, aplicadas por Flyway antes
de Hibernate. Cada base cuenta con su propio historial y checksums.
Hibernate solamente valida (`ddl-auto=validate`). No se ejecuta el
antiguo contenedor migrate-ticket ni el inicializador SQL posterior a JPA.
Los scripts de db/migrations y scripts/migration son antecedentes/manuales
de importacion: no ejecutarlos sobre una base administrada por Flyway.

- V1 crea las tablas base y adopta columnas de las versiones historicas conocidas.
- Lugar y Ticket: V2 conserva el procedimiento monetario sin redondear;
  V3 garantiza los indices unicos previos. Cliente y Evento incluyen indices en V1.
- No se elimina ninguna fila, no se reinician secuencias de bases de la app.
  La unica restriccion que se retira es la unicidad antigua de notificaciones,
  reemplazada por la unicidad por tipo, referencia, evento y cliente.
- Si un esquema no coincide con los estados admitidos, la validacion o migracion
  debe fallar. Resolver incompatibilidades sin borrar datos, no editar el historial.
- Las versiones aplicadas son inmutables; correcciones posteriores llevan una nueva V.
- Flyway clean esta deshabilitado. Las pruebas no usan las bases del portfolio.
- B02-01 actualiza a Spring Boot 4.1.3 y al Flyway gestionado por su BOM,
  con el modulo PostgreSQL explicito. Las migraciones existentes deben conservar
  sus checksums; validar los historiales creados con Flyway 9 antes del despliegue.

### Instalacion nueva

Crear las bases y levantar los servicios. Flyway crea las tablas automaticamente
y Hibernate verifica el resultado. No es necesario un proceso de migracion adicional.

### Adopcion de una base existente (solo versiones historicas conocidas)

1. Detener el Gateway y los cuatro servicios. Mantener las bases levantadas.
2. Crear y verificar backups de las cuatro PostgreSQL y conservar los originales.
   Probar primero en copias descartables y comparar datos, indices y secuencias.
3. Construir las imagenes nuevas, incluyendo la actualizacion compatible B02-01.
4. En la primera puesta en marcha usar TICKETYA_FLYWAY_ADOPT_EXISTING=true.
   Flyway registra un baseline 0 y aplica todas las versiones posteriores.
   No habilitar la adopcion sin confirmar la identidad de las bases y backups.
5. Comprobar los cuatro historiales, logs, conteos, montos, autenticacion, consultas.
   Volver a false y recrear los servicios; los scripts no se ejecutaran nuevamente.
6. Retirar el contenedor migrate-ticket anterior si esta presente (no borrar
   volumenes). No iniciar versiones antiguas que ejecuten Hibernate update
   ni volver a ejecutar scripts manuales.
7. Restaurar el backup y las versiones previas en caso de necesitar un rollback.
   No hay transaccion distribuida entre las cuatro bases.

### Pruebas

`EsquemaReproducibleIT` prueba esquema vacio, indices, historial, reinicio y
persistencia de una fila. `EsquemaLegadoIT` usa una base independiente con
estructura anterior, comprueba que la adopcion requiere permiso, conserva los
datos y valida que el reinicio ya no necesita permiso. Las ocho bases especificas
de esas pruebas deben estar vacias al empezar. Las tres bases de paginacion
pueden reutilizarse; sus fixtures eliminan las filas solo en la base descartable.
Todas estas bases son PostgreSQL 16 en 127.0.0.1:5439.

Las pruebas existentes de Lugar y CompraCommitIT pasan a validate para probar
el mismo esquema de la app. Usar siempre las bases dedicadas; no ejecutar con
URL productiva. LugarMultiInstanciaTest limpia la base descartable antes del
conteo global. ImportesMigracionIT conserva la prueba del bloque monetario.

## B02-24: paginacion

Parametros opcionales `pagina` (desde 0) y `tamano` (1..100). Se indican juntos,
con desplazamiento maximo Integer.MAX_VALUE; si son invalidos, HTTP 400.
Si faltan ambos, la API devuelve el array completo como antes. Si se especifica
una pagina mas alla de los resultados, devuelve [].

| Ruta | Orden | Implementacion |
| --- | --- | --- |
| /ticket/clientes/{idCliente} | id descendente | PostgreSQL, filtro por cliente antes del limite |
| /ticket/devoluciones | id descendente | PostgreSQL, filtro por estado antes del limite |
| /clientes/{id}/notificaciones | fecha descendente, id descendente | PostgreSQL |
| /evento/buscar | fecha ascendente, id ascendente, null al final | JPA Specification y Pageable, precios solo de la pagina |

En Evento, ordenar por precio o por relevancia con texto requiere comparar
todos los candidatos antes de recortar para mantener la semantica global.
Los precios pertenecen a Lugar y no se duplican en Evento; esta limitacion
permanece. La relevancia conserva la puntuacion existente. No se modifica el
formato JSON ni las reglas de autorizacion; la clave de cache incluye los
parametros nuevos. Los clientes que no soliciten paginacion aun cargan el
array completo (compatibilidad). Migrarlos gradualmente en la fase frontend.
No se afirma que todo listado interno de la aplicacion quede paginado.
