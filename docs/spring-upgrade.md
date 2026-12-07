# B02-01 — Actualizacion coordinada del backend

- Spring Boot 4.1.3 en Gateway, los cuatro servicios y http-common.
- Spring Cloud 2025.1.5, compatible con Boot 4.1.x.
- Conservar Java 17 como minimo; JDK 21 tambien es valido.
- Usar las versiones gestionadas por los BOM, incluyendo Spring Security,
  Hibernate, Jackson 3 y Flyway. Flyway necesita el modulo PostgreSQL.
- Cambiar los starters MVC, JWT y Gateway por sus nombres actuales.
- Jackson: conservar los defaults JSON anteriores en MVC, los deserializadores
  estrictos de precios y asientos y las anotaciones de serializacion.
- Usar Nimbus para emitir JWT (HS256, mismo secreto, issuer, subject, roles
  como string y expiracion de una hora). No cambiar permisos ni invalidar
  tokens anteriores deliberadamente.
- Mantener los cuatro destinos/rutas/filtros de Gateway, ahora bajo
  spring.cloud.gateway.server.webflux. Mongo usa spring.mongodb.uri con la misma
  variable TICKETYA_MONGO_URI.
- Adaptar las pruebas a MockitoBean/MockitoSpyBean y las nuevas auto-configuraciones.

## Verificacion

1. Ejecutar clean test-compile en el reactor Maven completo.
2. Ejecutar las pruebas de paginacion sobre las bases de prueba creadas con
   Flyway 9; no alterar sus historiales. Validar que Flyway nuevo puede leerlos.
3. En bases de prueba nuevas y vacias ejecutar EsquemaReproducibleIT y
   EsquemaLegadoIT en los cuatro servicios. No habilitar baseline automaticamente.
4. Ejecutar toda la regresion, incluyendo GatewayRoutingTest, los JWT, las
   integraciones PostgreSQL, MongoDB y Redis que no se incluyen por defecto.
5. Construir las cinco imagenes; verificar la configuracion Compose.
6. Seguir el procedimiento de copias de seguridad y adopcion en
   [database-schema-pagination.md](database-schema-pagination.md). No iniciar
   sobre datos reales hasta que las pruebas anteriores pasen.

No se modifica el contenido de las migraciones Flyway V1/V2/V3, los
contratos OpenAPI ni el frontend. Las pruebas deben confirmar la compatibilidad.

## Referencias

- https://spring.io/blog/2026/11/20/spring-boot-4-1-3-available-now/
- https://spring.io/blog/2026/11/20/spring-cloud-2025-1-5-has-been-released/
- https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide
- https://github.com/FasterXML/jackson/blob/main/jackson3/MIGRATING_TO_JACKSON_3.md
