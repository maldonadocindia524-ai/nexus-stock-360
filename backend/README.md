# Backend NEXUS STOCK 360

API REST con Java 21, Spring Boot 4, Spring Data JPA, Flyway y PostgreSQL.

## Ejecutar

Requiere PostgreSQL encendido (`docker compose up -d` en la raíz del proyecto).

```bash
./mvnw spring-boot:run      # en Windows: mvnw.cmd spring-boot:run
```

- API: http://localhost:8090/api/estado
- Salud: http://localhost:8090/actuator/health

Las credenciales se leen del archivo `.env` de la raíz; no se escriben en el código.

## Inicio de sesión (HU-01)

| Método y ruta | Acceso | Descripción |
|---|---|---|
| `POST /api/auth/login` | Público | Email y contraseña → token de acceso (15 min) y cookie de renovación |
| `POST /api/auth/renovar` | Cookie | Token de acceso nuevo; rota la cookie |
| `POST /api/auth/cerrar-sesion` | Cookie | Revoca la sesión |
| `GET /api/auth/yo` | Autenticado | Datos del usuario del token |
| `GET /api/usuarios` | ADMINISTRADOR | Lista de cuentas |

Todo lo demás requiere la cabecera `Authorization: Bearer <token>`. Los permisos por rol se declaran con `@PreAuthorize` en cada endpoint.

- En desarrollo, las cuentas `admin@`, `supervisor@`, `vendedor@`, `bodega@` y `cliente@nexusstock.test` usan la contraseña `Nexus2026!`.
- En producción la variable `JWT_SECRETO` (32 o más caracteres aleatorios) es obligatoria; ver `.env.example`.

## Pruebas

```bash
./mvnw verify
```

Las pruebas de integración levantan su propio PostgreSQL 17 temporal con Testcontainers (requiere Docker Desktop abierto); nunca tocan la base de desarrollo.

## Base de datos

- Esquema: migraciones por módulo en `src/main/resources/db/migration` (`V1` a `V8`).
- Datos de prueba: `src/main/resources/db/datos-prueba`, solo en el perfil `dev` (perfil por defecto en desarrollo).
- Documentación del modelo: [`documentos/modelo-datos.docx`](../documentos/modelo-datos.docx).

## Organización del código

Un paquete por módulo del negocio (no por capa técnica), para que cada módulo se entienda solo:

```
cl.nexusstock.backend
├── estado/        verificación de la API (Sprint 0)
├── seguridad/     inicio de sesión, tokens y roles      (Sprint 2)
├── auditoria/     registro de acciones relevantes       (Sprint 2)
├── catalogo/      productos, categorías y marcas        (Sprint 2)
├── inventario/    saldos, movimientos y transferencias  (Sprint 3)
├── venta/         POS, pedidos y pagos simulados        (Sprints 4-5)
└── offline/       cupos, operaciones y sincronización   (Sprints 7-9)
```

Dentro de cada módulo:

| Clase | Responsabilidad |
|---|---|
| `XxxController` | Recibe la petición HTTP y valida la entrada. Sin lógica de negocio. |
| `XxxService` | Reglas de negocio y transacciones. |
| `XxxRepository` | Acceso a datos (Spring Data JPA). |
| `Xxx` (entidad) | Tabla de la base de datos. |
| `XxxRequest` / `XxxResponse` | Datos que entran y salen de la API (records). Nunca se expone la entidad. |

## Reglas

- El esquema de la base de datos solo cambia mediante migraciones Flyway en `src/main/resources/db/migration` (`V1__descripcion.sql`, `V2__...`). Hibernate solo valida.
- Los errores se responden en formato estándar RFC 9457 (`application/problem+json`).
- Todo el código, nombres y mensajes en español; nombres de clases y métodos descriptivos.
- Cada historia de usuario lleva sus pruebas antes de considerarse terminada (Definition of Done).
