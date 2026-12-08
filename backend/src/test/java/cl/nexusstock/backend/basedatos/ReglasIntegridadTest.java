package cl.nexusstock.backend.basedatos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import cl.nexusstock.backend.TestcontainersConfiguration;

/**
 * Comprueba que las reglas de integridad del informe (sección 13.4) se cumplen
 * en la propia base de datos, aunque el backend tuviera un error.
 * Cada prueba se revierte al terminar (@Transactional), así no se afectan entre sí.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class ReglasIntegridadTest {

    private static final int TABLAS_DEL_MODELO = 25; // 23 del informe (13.3) + token_renovacion (HU-01) + detalle_pedido (HU-05)
    private static final int MIGRACIONES_DEL_ESQUEMA = 11;

    @Autowired
    private JdbcTemplate jdbc;

    @Nested
    class Esquema {

        @Test
        void aplica_todas_las_migraciones_sin_errores() {
            Integer aplicadas = jdbc.queryForObject(
                    "select count(*) from flyway_schema_history where version is not null and success", Integer.class);
            Integer fallidas = jdbc.queryForObject(
                    "select count(*) from flyway_schema_history where not success", Integer.class);

            assertThat(aplicadas).isEqualTo(MIGRACIONES_DEL_ESQUEMA);
            assertThat(fallidas).isZero();
        }

        @Test
        void crea_todas_las_tablas_del_modelo() {
            Integer tablas = jdbc.queryForObject("""
                    select count(*) from information_schema.tables
                    where table_schema = 'public' and table_type = 'BASE TABLE'
                      and table_name <> 'flyway_schema_history'
                    """, Integer.class);

            assertThat(tablas).isEqualTo(TABLAS_DEL_MODELO);
        }

        @Test
        void los_datos_de_prueba_cuadran_con_su_historial() {
            Integer saldosDescuadrados = jdbc.queryForObject("""
                    select count(*) from inventario i
                    where i.cantidad_fisica <> (
                        select coalesce(sum(m.cantidad), 0) from movimiento_inventario m
                        where m.producto_id = i.producto_id and m.ubicacion_id = i.ubicacion_id
                          and m.tipo = 'ENTRADA')
                    """, Integer.class);

            assertThat(contar("producto")).isPositive();
            assertThat(saldosDescuadrados).isZero();
        }
    }

    @Nested
    class Seguridad {

        @Test
        void el_email_es_unico_sin_distinguir_mayusculas() {
            assertRechaza("""
                    insert into usuario (nombre, email, password_hash, rol_id)
                    values ('Duplicado', 'ADMIN@nexusstock.test', '!', (select rol_id from rol where nombre = 'CLIENTE'))
                    """);
        }
    }

    @Nested
    class Inventario {

        @Test
        void el_stock_fisico_no_puede_ser_negativo() {
            assertRechaza("update inventario set cantidad_fisica = -1 where inventario_id = ?", unInventario());
        }

        @Test
        void lo_reservado_no_puede_superar_el_stock_fisico() {
            assertRechaza("update inventario set cantidad_reservada = cantidad_fisica + 1 where inventario_id = ?",
                    unInventario());
        }

        @Test
        void hay_un_solo_saldo_por_producto_y_ubicacion() {
            assertRechaza("""
                    insert into inventario (producto_id, ubicacion_id, cantidad_fisica)
                    select producto_id, ubicacion_id, 1 from inventario where inventario_id = ?
                    """, unInventario());
        }

        @Test
        void el_numero_de_serie_es_unico() {
            assertRechaza("""
                    insert into unidad_serializada (producto_id, ubicacion_id, numero_serie)
                    select producto_id, ubicacion_id, numero_serie from unidad_serializada limit 1
                    """);
        }

        @Test
        void una_transferencia_no_puede_tener_el_mismo_origen_y_destino() {
            long tienda = id("select ubicacion_id from ubicacion where tipo = 'TIENDA' limit 1");
            assertRechaza("insert into transferencia (origen_id, destino_id, usuario_id) values (?, ?, ?)",
                    tienda, tienda, usuario("bodega@nexusstock.test"));
        }

        @Test
        void un_ajuste_de_stock_exige_motivo() {
            assertRechaza("""
                    insert into movimiento_inventario (producto_id, ubicacion_id, tipo, cantidad, usuario_id)
                    select producto_id, ubicacion_id, 'AJUSTE_NEGATIVO', 1, ? from inventario where inventario_id = ?
                    """, usuario("bodega@nexusstock.test"), unInventario());
        }
    }

    @Nested
    class VentasYPagos {

        @Test
        void una_linea_con_numero_de_serie_tiene_cantidad_uno() {
            long venta = crearVentaPos();
            long unidad = id("select unidad_id from unidad_serializada limit 1");

            assertRechaza("""
                    insert into detalle_venta (venta_id, producto_id, unidad_id, cantidad, precio_unitario)
                    select ?, producto_id, unidad_id, 2, 1000 from unidad_serializada where unidad_id = ?
                    """, venta, unidad);
        }

        @Test
        void una_unidad_serializada_no_puede_venderse_dos_veces() {
            long unidad = id("select unidad_id from unidad_serializada limit 1");
            String vender = """
                    insert into detalle_venta (venta_id, producto_id, unidad_id, cantidad, precio_unitario)
                    select ?, producto_id, unidad_id, 1, 1000 from unidad_serializada where unidad_id = ?
                    """;
            jdbc.update(vender, crearVentaPos(), unidad);

            assertRechaza(vender, crearVentaPos(), unidad);
        }

        @Test
        void una_venta_anulada_devuelve_su_numero_de_serie() {
            long unidad = id("select unidad_id from unidad_serializada limit 1");
            long anulada = crearVentaPos();
            jdbc.update("""
                    insert into detalle_venta (venta_id, producto_id, unidad_id, cantidad, precio_unitario)
                    select ?, producto_id, unidad_id, 1, 1000 from unidad_serializada where unidad_id = ?
                    """, anulada, unidad);
            jdbc.update("update detalle_venta set vigente = false where venta_id = ?", anulada);

            assertThat(jdbc.update("""
                    insert into detalle_venta (venta_id, producto_id, unidad_id, cantidad, precio_unitario)
                    select ?, producto_id, unidad_id, 1, 1000 from unidad_serializada where unidad_id = ?
                    """, crearVentaPos(), unidad)).isEqualTo(1);
        }

        @Test
        void todo_pago_pertenece_a_un_pedido_o_a_una_venta() {
            assertRechaza("insert into intento_pago (idempotency_key, monto) values (?, 1000)", UUID.randomUUID());
        }

        @Test
        void la_clave_de_idempotencia_del_pago_es_unica() {
            UUID clave = UUID.randomUUID();
            String pagar = "insert into intento_pago (venta_id, idempotency_key, monto) values (?, ?, 1000)";
            jdbc.update(pagar, crearVentaPos(), clave);

            assertRechaza(pagar, crearVentaPos(), clave);
        }
    }

    @Nested
    class ContingenciaOffline {

        @Test
        void el_uso_del_cupo_no_puede_superar_lo_autorizado() {
            long autorizacion = id("""
                    insert into autorizacion_offline (dispositivo_id, vence_en)
                    values (?, now() + interval '24 hours') returning autorizacion_id
                    """, unDispositivo());

            assertRechaza("""
                    insert into asignacion_offline (autorizacion_id, producto_id, cantidad_autorizada, cantidad_usada)
                    values (?, (select producto_id from producto where sku = 'ACC-DAD-EXL110'), 5, 6)
                    """, autorizacion);
        }

        @Test
        void una_operacion_aceptada_debe_tener_su_venta() {
            assertRechaza("""
                    insert into operacion_offline (operacion_id, dispositivo_id, idempotency_key, numero_secuencia,
                                                   fecha_hora_local_pos, estado_sync)
                    values (?, ?, ?, 1, now(), 'ACCEPTED')
                    """, UUID.randomUUID(), unDispositivo(), UUID.randomUUID());
        }
    }

    @Nested
    class HistorialInmutable {

        @Test
        void un_movimiento_de_inventario_no_se_puede_modificar() {
            assertRechazaPorHistorial("update movimiento_inventario set cantidad = cantidad + 1 where movimiento_id = ?",
                    unMovimiento());
        }

        @Test
        void un_movimiento_de_inventario_no_se_puede_borrar() {
            assertRechazaPorHistorial("delete from movimiento_inventario where movimiento_id = ?", unMovimiento());
        }

        @Test
        void un_registro_de_auditoria_no_se_puede_modificar() {
            assertRechazaPorHistorial("update auditoria set accion = 'OTRA' where auditoria_id = ?", unRegistroDeAuditoria());
        }

        @Test
        void un_registro_de_auditoria_no_se_puede_borrar() {
            assertRechazaPorHistorial("delete from auditoria where auditoria_id = ?", unRegistroDeAuditoria());
        }

        private long unRegistroDeAuditoria() {
            return id("""
                    insert into auditoria (accion, entidad, entidad_id) values ('PRUEBA', 'producto', '1')
                    returning auditoria_id
                    """);
        }
    }

    // ---------------------------------------------------------------- ayudas

    private void assertRechaza(String sql, Object... parametros) {
        assertThatThrownBy(() -> jdbc.update(sql, parametros))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private void assertRechazaPorHistorial(String sql, Object... parametros) {
        assertThatThrownBy(() -> jdbc.update(sql, parametros))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("historial inmutable");
    }

    private long crearVentaPos() {
        return id("""
                insert into venta (usuario_id, dispositivo_id, canal, total)
                values (?, ?, 'POS', 1000) returning venta_id
                """, usuario("vendedor@nexusstock.test"), unDispositivo());
    }

    private long id(String sql, Object... parametros) {
        Long id = jdbc.queryForObject(sql, Long.class, parametros);
        assertThat(id).as("la consulta debe devolver un identificador: %s", sql).isNotNull();
        return id;
    }

    private long usuario(String email) {
        return id("select usuario_id from usuario where email = ?", email);
    }

    private long unDispositivo() {
        return id("select dispositivo_id from dispositivo_pos limit 1");
    }

    private long unInventario() {
        return id("select inventario_id from inventario where cantidad_fisica > 0 limit 1");
    }

    private long unMovimiento() {
        return id("select movimiento_id from movimiento_inventario limit 1");
    }

    private int contar(String tabla) {
        Integer total = jdbc.queryForObject("select count(*) from " + tabla, Integer.class);
        return total == null ? 0 : total;
    }
}
