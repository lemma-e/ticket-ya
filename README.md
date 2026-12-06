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

## Autores

- **Ignacio Lemma:** desarrollador y responsable de la evolución de Ticket-Ya 2.0
