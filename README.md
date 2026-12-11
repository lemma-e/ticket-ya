# Ticket-Ya

Plataforma de gestión de eventos, reservas y venta de entradas basada en una arquitectura de microservicios.

## Tecnologías

- Java 17
- Spring Boot 4.1.3
- Spring Cloud Gateway (Spring Cloud 2025.1.5)
- Angular
- PostgreSQL
- MongoDB
- Redis
- Docker Compose

## Estado del proyecto

En proceso.

## Origen

Proyecto desarrollado originalmente en la materia Arquitecturas Web de TUDAI, Facultad de Ciencias Exactas, UNICEN.

[Repositorio original](https://github.com/Teran-Pedro-Fabian/EntregasArquitecturaWeb)

## Ejecución local

1. Copiar el archivo `.env.example` a `.env`.
2. Completar las variables de entorno requeridas con credenciales propias. Las cuentas privilegiadas requieren hashes BCrypt; consultar [configuración y migración](docs/privileged-credential-security.md) antes de iniciar o actualizar Cliente.
3. Generar el par de claves RSA fuera del repositorio (una sola vez por entorno):
   ```powershell
   java scripts/security/GenerateJwtKeys.java ../ticketya-keys
   ```
   Configurar `TICKETYA_JWT_KEY_DIR` si se utiliza otra ubicación. Consultar
   [gestión y rotación JWT](docs/jwt-security.md) antes de actualizar una instalación existente.
4. Configurar `TICKETYA_DEMO_SEED=true` si se desean cargar los datos de demostración.

Desde la raíz del repositorio:

```powershell
docker compose --profile apps up -d --build
```

- Frontend: http://localhost:4200
- API Gateway: http://localhost:8080
- Mailpit: http://localhost:8025

[Compilacion Maven y configuracion HTTP compartida](docs/http-client-build.md)

[Proteccion del login y limites de intentos](docs/login-protection.md)

[Cuota de reservas activas contra abuso de inventario](docs/reservation-abuse-protection.md)

## Autores

- **Ignacio Lemma:** desarrollador y responsable de la evolución de Ticket-Ya 2.0

## Pruebas de integración de preferencias

Las pruebas verifican la titularidad de las preferencias,
la concurrencia y la autorización HTTP sobre MongoDB real.

Desde la raíz del repositorio, levantar una instancia aislada:

```powershell
docker run --rm -d --name ticketya-mongodb-test -p 127.0.0.1:27018:27017 mongo:7
```

Verificar que MongoDB esté disponible:

```powershell
docker exec ticketya-mongodb-test mongosh --quiet --eval "db.adminCommand({ping:1}).ok"
```

Ejecutar las pruebas:

```powershell
mvn -f backend/pom.xml -pl cliente-service -am "-Dtest=PreferenciasOwnershipIT,PreferenciasAuthorizationIT,RecomendacionMongoIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

Detener el contenedor de pruebas:

```powershell
docker stop ticketya-mongodb-test
```

Estas pruebas utilizan bases temporales independientes y no
modifican los datos de la aplicación.

Las suites de integración se ejecutan explícitamente y no forman
parte de la ejecución habitual de `mvn test`
### Migraciones de bases de datos y paginacion

Los cuatro servicios usan migraciones versionadas antes de validar el esquema con Hibernate.
Ver [instalacion, adopcion de datos existentes, pruebas y contrato de paginacion](docs/database-schema-pagination.md).
