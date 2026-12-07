# Ticket-Ya

Plataforma de gestión de eventos, reservas y venta de entradas basada en una arquitectura de microservicios.

## Tecnologías

- Java 17
- Spring Boot
- Spring Cloud Gateway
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
2. Completar las variables de entorno requeridas con credenciales propias.
3. Configurar `TICKETYA_DEMO_SEED=true` si se desean cargar los datos de demostración.

Desde la raíz del repositorio:

```powershell
docker compose --profile apps up -d --build
```

- Frontend: http://localhost:4200
- API Gateway: http://localhost:8080
- Mailpit: http://localhost:8025

[Compilacion Maven y configuracion HTTP compartida](docs/http-client-build.md)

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
mvn -f backend/cliente-service/pom.xml "-Dtest=PreferenciasOwnershipIT,PreferenciasAuthorizationIT,RecomendacionMongoIT" test
```

Detener el contenedor de pruebas:

```powershell
docker stop ticketya-mongodb-test
```

Estas pruebas utilizan bases temporales independientes y no
modifican los datos de la aplicación.

Las suites de integración se ejecutan explícitamente y no forman
parte de la ejecución habitual de `mvn test`