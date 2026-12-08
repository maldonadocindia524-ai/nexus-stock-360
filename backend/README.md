# Backend NEXUS STOCK 360

API REST con Java 21, Spring Boot 4, Spring Data JPA, Flyway y PostgreSQL.

## Ejecutar

Requiere PostgreSQL encendido (`docker compose up -d` en la raíz del proyecto).

```bash
./mvnw spring-boot:run      # en Windows: mvnw.cmd spring-boot:run
```

- API: http://localhost:8090/api/estado
- Salud: http://localhost:8090/actuator/health
- Documentación interactiva (solo perfil dev): http://localhost:8090/swagger-ui.html

Las credenciales se leen del archivo `.env` de la raíz; no se escriben en el código.

## Inicio de sesión (HU-01)

| Método y ruta | Acceso | Descripción |
|---|---|---|
| `POST /api/auth/login` | Público | Email y contraseña → token de acceso (15 min) y cookie de renovación |
| `POST /api/auth/renovar` | Cookie | Token de acceso nuevo; rota la cookie |
| `POST /api/auth/cerrar-sesion` | Cookie | Revoca la sesión |
| `GET /api/auth/yo` | Autenticado | Datos del usuario del token |
| `GET /api/usuarios` | ADMINISTRADOR | Lista de cuentas |

## Catálogo (HU-02)

| Método y ruta | Acceso | Descripción |
|---|---|---|
| `GET /api/productos?texto=&categoriaId=&marcaId=&pagina=&tamano=` | Personal | Búsqueda sin tildes por nombre o SKU, paginada (máx. 100) |
| `GET /api/productos/{id}` | Personal | Un producto (desactivados solo para administración) |
| `POST /api/productos` · `PUT /api/productos/{id}` | ADMINISTRADOR | Crear y editar |
| `POST /api/productos/{id}/desactivar` · `/activar` | ADMINISTRADOR | Los productos no se borran |
| `GET` / `POST /api/categorias` y `/api/marcas` | Personal / ADMINISTRADOR | Listar y crear |

## Inventario (HU-03)

| Método y ruta | Acceso | Descripción |
|---|---|---|
| `GET /api/ubicaciones` | Personal | Tienda y bodega |
| `GET /api/inventario?texto=&ubicacionId=&pagina=&tamano=` | Personal | Stock por producto y ubicación: físico, reservado, cupo offline y disponible |
| `GET /api/inventario/unidades?productoId=&ubicacionId=` | Personal | Números de serie disponibles |
| `GET /api/inventario/movimientos?productoId=&ubicacionId=` | Personal | Historial inmutable, del más reciente al más antiguo |
| `POST /api/inventario/movimientos` | BODEGUERO, SUPERVISOR, ADMINISTRADOR | Recepción (`ENTRADA`) o salida (`SALIDA`); los ajustes (`AJUSTE_POSITIVO` / `AJUSTE_NEGATIVO`) solo SUPERVISOR y ADMINISTRADOR |

- Disponible = físico − reservado − asignado a cupos offline vigentes. Restar stock es una actualización condicional: si no alcanza responde 409, también con operaciones simultáneas.
- Salidas y ajustes exigen motivo. Cada operación deja su movimiento y su auditoría en la misma transacción.
- Productos con número de serie: una unidad y un movimiento por serie.

## Transferencias (HU-04)

| Método y ruta | Acceso | Descripción |
|---|---|---|
| `GET /api/transferencias?estado=&pagina=&tamano=` | Personal | Transferencias, de la más reciente a la más antigua |
| `GET /api/transferencias/{id}` | Personal | Detalle con productos y números de serie |
| `POST /api/transferencias` | BODEGUERO, SUPERVISOR, ADMINISTRADOR | Prepara una transferencia (no mueve stock) |
| `POST /api/transferencias/{id}/enviar` | BODEGUERO, SUPERVISOR, ADMINISTRADOR | Saca el stock del origen; queda en tránsito |
| `POST /api/transferencias/{id}/recibir` | Personal | Ingresa el stock al destino |
| `POST /api/transferencias/{id}/anular` | BODEGUERO, SUPERVISOR, ADMINISTRADOR | Anula una transferencia preparada |

- Estados: `PREPARADA` → `ENVIADA` → `RECIBIDA`, o `PREPARADA` → `ANULADA`. Cada cambio de estado es condicional: un paso fuera de orden o repetido responde 409.
- Enviar y recibir usan las mismas operaciones de stock que HU-03 (`OperacionesStock`) y dejan movimientos `TRANSFERENCIA_SALIDA` / `TRANSFERENCIA_ENTRADA` con el código `TRF-000001` como referencia.
- Lo enviado y aún no recibido aparece como `enTransito` en el saldo del destino y no cuenta como disponible.

## Pedidos web con reserva (HU-05)

| Método y ruta | Acceso | Descripción |
|---|---|---|
| `POST /api/pedidos` | CLIENTE | Crea el pedido y reserva su stock (201) |
| `GET /api/pedidos/mios` | CLIENTE | Pedidos propios, del más reciente al más antiguo |
| `GET /api/pedidos/{id}` | CLIENTE (los propios) y personal | Detalle con precio, reservas y vencimiento |
| `POST /api/pedidos/{id}/cancelar` | CLIENTE | Cancela un pedido pendiente de pago y libera su stock |

- Cada producto se reserva completo en una ubicación (bodega primero, después tienda) con una actualización condicional: dos compras de la última unidad no pueden ganar ambas. Si un producto no alcanza, no se reserva nada (409).
- La reserva dura `nexus.reservas.duracion` (15 min). `LiberadorReservas` revisa cada `nexus.reservas.revision` (30 s) y libera las vencidas, salvo pedidos con un pago aprobado, pendiente o por verificar. Se apaga con `nexus.reservas.liberacion-automatica=false`.
- El precio se copia al pedido (`detalle_pedido`, migración V10). Reservar no deja movimiento de inventario: la venta lo registra al confirmar el pago (HU-10).

## Pagos simulados (HU-10)

| Método y ruta | Acceso | Descripción |
|---|---|---|
| `POST /api/pagos` | CLIENTE (sus pedidos); personal (ventas, HU-09) | Registra un intento con su `idempotencyKey` y la respuesta simulada: 201 si es nuevo, 200 si la clave ya se usó para lo mismo |
| `GET /api/pagos/{id}` | CLIENTE (los propios) y personal | Estado de un intento |
| `POST /api/pagos/{id}/resolver` | Quien puede pagar ese pedido o venta | Resuelve un pago pendiente o por verificar como `APROBADO` o `RECHAZADO` |
| `POST /api/pagos/{id}/cancelar` | Quien puede pagar ese pedido o venta | Cancela un pago pendiente o por verificar |

- Simulador académico: no recibe datos de tarjeta ni se conecta a una pasarela. `respuesta` es `APROBAR`, `RECHAZAR`, `PENDIENTE` o `SIN_RESPUESTA` (queda `POR_VERIFICAR`).
- **Idempotencia:** la misma clave para el mismo pedido devuelve el intento ya registrado, sin cobrar de nuevo; para otro pedido responde 409. Antes de mirar la clave se bloquea el pedido (`FOR UPDATE`), así dos pagos simultáneos se ordenan y solo uno se aprueba.
- Solo un pago pendiente o por verificar a la vez por pedido (409). No se paga un pedido vencido, cancelado o ya pagado (409).
- Al aprobarse, en la misma transacción: pedido `PAGADO`, reservas `CONFIRMADA`, venta web (`VTA-000001`) con su detalle, stock físico y reservado descontados, unidades `VENDIDA`, movimiento `VENTA` y auditoría. `GET /api/pedidos/{id}` incluye los pagos del pedido.

## Venta presencial en el POS (HU-09)

| Método y ruta | Acceso | Descripción |
|---|---|---|
| `GET /api/pos/dispositivos` | Personal | Puntos de venta activos y su ubicación |
| `POST /api/ventas` | ADMINISTRADOR, SUPERVISOR, VENDEDOR | Venta pendiente de pago que aparta su stock en la ubicación del POS (201) |
| `GET /api/ventas?dispositivoId=&pagina=&tamano=` | Personal | Ventas, de la más reciente a la más antigua |
| `GET /api/ventas/{id}` | Personal | Comprobante interno: fecha, vendedor, POS, productos, números de serie, total y pagos |
| `POST /api/ventas/{id}/anular` | ADMINISTRADOR, SUPERVISOR, VENDEDOR | Anula una venta pendiente sin pago en curso y devuelve su stock |

- Apartar usa la misma actualización condicional que la reserva web: el POS y la tienda web no pueden vender ambos la última unidad. Si un producto no alcanza, no se aparta nada (409). En productos serializados se indican los `numerosSerie` de las unidades entregadas (quedan `RESERVADA`).
- Se cobra con `POST /api/pagos` indicando `ventaId` (solo el personal). Al aprobarse: venta `CONFIRMADA`, stock físico y apartado descontados, unidades `VENDIDA`, movimiento `VENTA` con el código `VTA` y auditoría.
- Al anular, las líneas quedan con `vigente = false` (migración V11): se conservan como historial y el número de serie se puede vender de nuevo.

«Personal» = ADMINISTRADOR, SUPERVISOR, VENDEDOR y BODEGUERO.

Todo lo demás requiere la cabecera `Authorization: Bearer <token>`. Los permisos por rol se declaran con `@PreAuthorize` en cada endpoint.

- En desarrollo, las cuentas `admin@`, `supervisor@`, `vendedor@`, `bodega@` y `cliente@nexusstock.test` usan la contraseña `Nexus2026!`.
- En producción la variable `JWT_SECRETO` (32 o más caracteres aleatorios) es obligatoria; ver `.env.example`.

## Documentación de la API (HE-03)

El contrato OpenAPI 3.1 se genera a partir del código, así que siempre coincide con lo que la API hace.

- **Swagger UI:** http://localhost:8090/swagger-ui.html — inicia sesión con `POST /api/auth/login`, copia `tokenAcceso`, pulsa **Authorize** y prueba cualquier endpoint.
- **Contrato JSON:** http://localhost:8090/v3/api-docs
- **Copia versionada:** [`documentos/api/openapi.json`](../documentos/api/openapi.json). Para actualizarla: `./mvnw verify` deja la versión nueva en `target/openapi.json`.
- Solo se publica con el perfil `dev`. En producción `springdoc.api-docs.enabled=false`: ni el contrato ni Swagger UI quedan expuestos.
- Todos los errores (incluidos 401 y 403) están descritos con el esquema `ProblemDetail` (RFC 9457).

## Pruebas

```bash
./mvnw verify
```

Las pruebas de integración levantan su propio PostgreSQL 17 temporal con Testcontainers (requiere Docker Desktop abierto); nunca tocan la base de desarrollo.

## Base de datos

- Esquema: migraciones por módulo en `src/main/resources/db/migration` (`V1` a `V11`).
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
├── comun/         errores RFC 9457 y documentación OpenAPI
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
