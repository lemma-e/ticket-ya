# Clientes HTTP compartidos

`backend/http-common` es una biblioteca JAR interna de Java 17. No es un
microservicio desplegable, no tiene contenedor propio y no conoce entidades
ni reglas de negocio.

Cliente usa RestClient para consultar endpoints publicos con timeouts y
trazabilidad. Evento y Ticket usan RestTemplate con los mismos timeouts,
trazabilidad, clave interna y sus politicas existentes para GET. Cada
RestTemplate mantiene su propio estado del circuito. No se agregan
reintentos automaticos a Cliente ni a operaciones de escritura.

## Compilacion y pruebas

Desde la raiz, construir mediante el reactor Maven:

```bash
mvn -f backend/pom.xml -pl cliente-service,evento-service,ticket-service -am clean test
```

Para usar los POM de cada servicio por separado, instalar primero la
biblioteca en el repositorio Maven local y repetir la instalacion cuando
cambie el modulo compartido:

```bash
mvn -f backend/http-common/pom.xml clean install
mvn -f backend/security-common/pom.xml clean install
mvn -f backend/cliente-service/pom.xml test
mvn -f backend/evento-service/pom.xml test
mvn -f backend/ticket-service/pom.xml test
```

Importar `backend/pom.xml` en IntelliJ permite trabajar con todos los modulos.
Las pruebas IT que requieren MongoDB y PostgreSQL aislados conservan sus
instrucciones de ejecucion. No ejecutar esas pruebas contra datos reales.

Docker Compose construye la biblioteca dentro de cada una de las imagenes
de Cliente, Evento y Ticket, sin necesidad de instalarla en el host:

```bash
docker compose --profile apps build cliente evento ticket
```

Para construir una imagen individual fuera de Compose se usa el contexto
`backend`, por ejemplo:

```bash
docker build -f backend/evento-service/Dockerfile backend
```

## Politicas y variables

| Propiedad | Variable de entorno | Valor por defecto |
| --- | --- | --- |
| ticketya.http.connect-timeout-ms | TICKETYA_HTTP_CONNECT_TIMEOUT_MS | 2000 |
| ticketya.http.read-timeout-ms | TICKETYA_HTTP_READ_TIMEOUT_MS | 5000 |
| ticketya.http.get-retries | TICKETYA_HTTP_GET_RETRIES | 1 |
| ticketya.http.retry-delay-ms | TICKETYA_HTTP_RETRY_DELAY_MS | 150 |
| ticketya.cb.fallos | TICKETYA_CB_FALLOS | 3 |
| ticketya.cb.pausa-ms | TICKETYA_CB_PAUSA_MS | 10000 |

Los dos timeouts deben ser mayores que cero. Las cuatro ultimas propiedades
se aplican solo a Evento y Ticket. El reintento GET conserva su limite y
los codigos 502, 503, 504 y fallos de E/S; el Circuit Breaker observa el
resultado final. El Gateway y Lugar no cambian sus configuraciones HTTP. Todos los servicios
comparten la política JWT de [security-common](jwt-security.md).
`X-TicketYa-Internal` se propaga solo en los clientes internos de Evento y
Ticket, no en el cliente publico de Cliente. No publicar claves ni tokens.
