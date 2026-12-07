# NEXUS STOCK 360

[![CI](https://github.com/maldonadocindia524-ai/nexus-stock-360/actions/workflows/ci.yml/badge.svg)](https://github.com/maldonadocindia524-ai/nexus-stock-360/actions/workflows/ci.yml)

Sistema omnicanal de inventario y punto de venta (POS) con modo offline para una tienda de instrumentos musicales (empresa simulada). Proyecto de titulación individual desarrollado con Scrum.

## Estructura

| Carpeta | Contenido |
|---|---|
| `backend/` | API REST con Java 21 y Spring Boot |
| `frontend/` | Tienda web, POS y panel con Next.js (PWA) |
| `documentos/` | Backlog, bitácora, registro de sprints y evidencias |
| `docker-compose.yml` | PostgreSQL para desarrollo local |

## Requisitos (todos gratuitos)

- Java 21 (Eclipse Temurin)
- Node.js 20 o superior
- Docker Desktop
- Git y VS Code

## Levantar la base de datos

```bash
cp .env.example .env    # la primera vez; luego cambiar la contraseña
docker compose up -d
docker compose ps       # el estado debe ser "healthy"
```

## Ejecutar todo en desarrollo

| Parte | Comando (desde su carpeta) | Dirección |
|---|---|---|
| Base de datos | `docker compose up -d` (raíz) | localhost:5432 |
| Backend | `mvnw.cmd spring-boot:run` (`backend/`) | http://localhost:8090/api/estado |
| Frontend | `npm run dev` (`frontend/`) | http://localhost:3000 |

Docker Desktop debe estar abierto. El backend usa el puerto 8090 para no chocar con otros proyectos en 8080.

## Estado

Sprint 0: entorno listo (PostgreSQL, backend y frontend conectados).
