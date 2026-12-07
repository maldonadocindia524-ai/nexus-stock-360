-- =============================================================================
-- Datos de prueba de la tienda de instrumentos (empresa simulada).
--
-- Solo se cargan en el perfil «dev» (ver application-dev.properties); nunca en producción.
-- Migración repetible de Flyway: se vuelve a ejecutar cuando este archivo cambia,
-- por eso cada inserción es idempotente (ON CONFLICT DO NOTHING / NOT EXISTS).
-- =============================================================================

-- Roles -----------------------------------------------------------------------
INSERT INTO rol (nombre)
VALUES ('ADMINISTRADOR'), ('SUPERVISOR'), ('VENDEDOR'), ('BODEGUERO'), ('CLIENTE'), ('SISTEMA')
ON CONFLICT (nombre) DO NOTHING;

-- Usuarios de demostración ----------------------------------------------------
-- password_hash = '!' significa «sin contraseña habilitada». Más abajo se asigna
-- la contraseña de demostración a las cuentas de personas (HU-01).
INSERT INTO usuario (nombre, email, password_hash, rol_id)
SELECT datos.nombre, datos.email, '!', rol.rol_id
FROM (VALUES
        ('Administración Demo', 'admin@nexusstock.test',     'ADMINISTRADOR'),
        ('Supervisión Demo',    'supervisor@nexusstock.test', 'SUPERVISOR'),
        ('Venta Demo',          'vendedor@nexusstock.test',   'VENDEDOR'),
        ('Bodega Demo',         'bodega@nexusstock.test',     'BODEGUERO'),
        ('Cliente Demo',        'cliente@nexusstock.test',    'CLIENTE'),
        ('Servicio Sistema',    'sistema@nexusstock.test',    'SISTEMA')
     ) AS datos (nombre, email, rol)
JOIN rol ON rol.nombre = datos.rol
WHERE NOT EXISTS (SELECT 1 FROM usuario u WHERE lower(u.email) = lower(datos.email));

-- Contraseña de demostración «Nexus2026!» (hash BCrypt, costo 12), solo en desarrollo.
-- La cuenta SISTEMA no tiene contraseña: es un servicio, no una persona.
UPDATE usuario
SET password_hash = '{bcrypt}$2a$12$1T7cKRQExlrbpIJQ1WoBU.z26xfk02chD0CNKG1jQ6Wk9pV9D0432'
WHERE password_hash = '!'
  AND lower(email) IN ('admin@nexusstock.test', 'supervisor@nexusstock.test', 'vendedor@nexusstock.test',
                       'bodega@nexusstock.test', 'cliente@nexusstock.test');

-- Catálogo --------------------------------------------------------------------
INSERT INTO categoria (nombre)
VALUES ('Guitarras'), ('Bajos'), ('Baterías y percusión'), ('Teclados'), ('Amplificadores'), ('Accesorios')
ON CONFLICT (nombre) DO NOTHING;

INSERT INTO marca (nombre)
VALUES ('Fender'), ('Gibson'), ('Ibanez'), ('Yamaha'), ('Roland'), ('Marshall'),
       ('Pearl'), ('D''Addario'), ('Ernie Ball'), ('Dunlop'), ('Vic Firth')
ON CONFLICT (nombre) DO NOTHING;

-- Precios en pesos chilenos.
INSERT INTO producto (sku, nombre, categoria_id, marca_id, precio, serializado)
SELECT datos.sku, datos.nombre, categoria.categoria_id, marca.marca_id, datos.precio, datos.serializado
FROM (VALUES
        ('GUI-FEN-STRAT',   'Guitarra eléctrica Fender Stratocaster Player',   'Guitarras',            'Fender',     1290000, TRUE),
        ('GUI-GIB-LP',      'Guitarra eléctrica Gibson Les Paul Standard',     'Guitarras',            'Gibson',     2990000, TRUE),
        ('GUI-YAM-C40',     'Guitarra clásica Yamaha C40',                     'Guitarras',            'Yamaha',      129990, FALSE),
        ('BAJ-IBA-SR300',   'Bajo eléctrico Ibanez SR300E',                    'Bajos',                'Ibanez',      449990, TRUE),
        ('BAT-PEA-ROADSHOW','Batería acústica Pearl Roadshow 5 cuerpos',       'Baterías y percusión', 'Pearl',       699990, TRUE),
        ('TEC-YAM-PSR',     'Teclado Yamaha PSR-E383',                         'Teclados',             'Yamaha',      219990, FALSE),
        ('TEC-ROL-FP30',    'Piano digital Roland FP-30X',                     'Teclados',             'Roland',      899990, TRUE),
        ('AMP-MAR-MG30',    'Amplificador Marshall MG30GFX',                   'Amplificadores',       'Marshall',    279990, FALSE),
        ('ACC-DAD-EXL110',  'Cuerdas para guitarra eléctrica D''Addario EXL110','Accesorios',          'D''Addario',    8990, FALSE),
        ('ACC-ERN-SLINKY',  'Cuerdas Ernie Ball Regular Slinky',               'Accesorios',           'Ernie Ball',    8490, FALSE),
        ('ACC-DUN-PUAS12',  'Púas Dunlop Tortex 0,73 mm (12 unidades)',        'Accesorios',           'Dunlop',        5990, FALSE),
        ('ACC-VIC-5A',      'Baquetas Vic Firth American Classic 5A',          'Accesorios',           'Vic Firth',    14990, FALSE)
     ) AS datos (sku, nombre, categoria, marca, precio, serializado)
JOIN categoria ON categoria.nombre = datos.categoria
JOIN marca ON marca.nombre = datos.marca
ON CONFLICT (sku) DO NOTHING;

-- Ubicaciones y dispositivos ----------------------------------------------------
INSERT INTO ubicacion (nombre, tipo)
VALUES ('Tienda Central', 'TIENDA'), ('Bodega Central', 'BODEGA')
ON CONFLICT (nombre) DO NOTHING;

INSERT INTO dispositivo_pos (nombre, ubicacion_id)
SELECT 'POS-01 Mesón principal', ubicacion_id FROM ubicacion WHERE nombre = 'Tienda Central'
ON CONFLICT (nombre) DO NOTHING;

-- Unidades serializadas -------------------------------------------------------
-- Incluye un solo ejemplar de la Gibson Les Paul en tienda: caso «última guitarra»
-- del guion de demostración (informe 17.10).
INSERT INTO unidad_serializada (producto_id, ubicacion_id, numero_serie)
SELECT producto.producto_id, ubicacion.ubicacion_id, datos.numero_serie
FROM (VALUES
        ('GUI-FEN-STRAT',    'Tienda Central', 'MX24001001'),
        ('GUI-FEN-STRAT',    'Tienda Central', 'MX24001002'),
        ('GUI-FEN-STRAT',    'Bodega Central', 'MX24001003'),
        ('GUI-GIB-LP',       'Tienda Central', '224530118'),
        ('BAJ-IBA-SR300',    'Tienda Central', 'I240611457'),
        ('BAJ-IBA-SR300',    'Bodega Central', 'I240611458'),
        ('BAT-PEA-ROADSHOW', 'Bodega Central', 'PRS-2024-0871'),
        ('TEC-ROL-FP30',     'Tienda Central', 'Z1L4521'),
        ('TEC-ROL-FP30',     'Bodega Central', 'Z1L4522')
     ) AS datos (sku, ubicacion, numero_serie)
JOIN producto ON producto.sku = datos.sku
JOIN ubicacion ON ubicacion.nombre = datos.ubicacion
ON CONFLICT (numero_serie) DO NOTHING;

-- Saldos de inventario ----------------------------------------------------------
-- Productos serializados: el saldo es el número de unidades disponibles en cada ubicación.
INSERT INTO inventario (producto_id, ubicacion_id, cantidad_fisica)
SELECT u.producto_id, u.ubicacion_id, count(*)
FROM unidad_serializada u
WHERE u.estado = 'DISPONIBLE'
GROUP BY u.producto_id, u.ubicacion_id
ON CONFLICT (producto_id, ubicacion_id) DO NOTHING;

-- Productos sin número de serie.
INSERT INTO inventario (producto_id, ubicacion_id, cantidad_fisica)
SELECT producto.producto_id, ubicacion.ubicacion_id, datos.cantidad
FROM (VALUES
        ('GUI-YAM-C40',    'Tienda Central',   6), ('GUI-YAM-C40',    'Bodega Central',  10),
        ('TEC-YAM-PSR',    'Tienda Central',   3), ('TEC-YAM-PSR',    'Bodega Central',   5),
        ('AMP-MAR-MG30',   'Tienda Central',   2), ('AMP-MAR-MG30',   'Bodega Central',   4),
        ('ACC-DAD-EXL110', 'Tienda Central',  40), ('ACC-DAD-EXL110', 'Bodega Central', 120),
        ('ACC-ERN-SLINKY', 'Tienda Central',  35), ('ACC-ERN-SLINKY', 'Bodega Central', 100),
        ('ACC-DUN-PUAS12', 'Tienda Central',  25), ('ACC-DUN-PUAS12', 'Bodega Central',  60),
        ('ACC-VIC-5A',     'Tienda Central',  15), ('ACC-VIC-5A',     'Bodega Central',  30)
     ) AS datos (sku, ubicacion, cantidad)
JOIN producto ON producto.sku = datos.sku
JOIN ubicacion ON ubicacion.nombre = datos.ubicacion
ON CONFLICT (producto_id, ubicacion_id) DO NOTHING;

-- Historial de la carga inicial -------------------------------------------------
-- Cada saldo tiene su movimiento de ENTRADA, para que historial y saldos cuadren.
-- Productos serializados: un movimiento por unidad.
INSERT INTO movimiento_inventario (producto_id, ubicacion_id, unidad_id, tipo, cantidad, referencia, usuario_id)
SELECT u.producto_id, u.ubicacion_id, u.unidad_id, 'ENTRADA', 1, 'CARGA_INICIAL', bodega.usuario_id
FROM unidad_serializada u
CROSS JOIN (SELECT usuario_id FROM usuario WHERE email = 'bodega@nexusstock.test') AS bodega
WHERE NOT EXISTS (
    SELECT 1 FROM movimiento_inventario m
    WHERE m.unidad_id = u.unidad_id AND m.referencia = 'CARGA_INICIAL');

-- Productos sin número de serie: un movimiento por saldo.
INSERT INTO movimiento_inventario (producto_id, ubicacion_id, tipo, cantidad, referencia, usuario_id)
SELECT i.producto_id, i.ubicacion_id, 'ENTRADA', i.cantidad_fisica, 'CARGA_INICIAL', bodega.usuario_id
FROM inventario i
JOIN producto p ON p.producto_id = i.producto_id AND NOT p.serializado
CROSS JOIN (SELECT usuario_id FROM usuario WHERE email = 'bodega@nexusstock.test') AS bodega
WHERE i.cantidad_fisica > 0
  AND NOT EXISTS (
    SELECT 1 FROM movimiento_inventario m
    WHERE m.producto_id = i.producto_id AND m.ubicacion_id = i.ubicacion_id
      AND m.referencia = 'CARGA_INICIAL');
