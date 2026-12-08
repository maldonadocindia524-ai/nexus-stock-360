package cl.nexusstock.backend.inventario;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import cl.nexusstock.backend.comun.ErrorNegocio;
import cl.nexusstock.backend.inventario.InventarioDtos.ProductoResumen;
import cl.nexusstock.backend.inventario.InventarioDtos.SaldoResponse;
import cl.nexusstock.backend.inventario.InventarioDtos.UbicacionResponse;

/**
 * Operaciones de stock compartidas por los movimientos manuales (HU-03) y las transferencias (HU-04).
 * Siempre se llaman dentro de una transacción abierta por el servicio.
 */
@Component
class OperacionesStock {

    /** Cantidad apartada en cupos offline abiertos de los POS de la ubicación del saldo {@code i}. */
    static final String ASIGNADA_OFFLINE = """
            (select coalesce(sum(a.cantidad_autorizada - a.cantidad_usada), 0)
               from asignacion_offline a
               join autorizacion_offline z on z.autorizacion_id = a.autorizacion_id
               join dispositivo_pos d on d.dispositivo_id = z.dispositivo_id
              where a.producto_id = i.producto_id
                and d.ubicacion_id = i.ubicacion_id
                and z.estado in ('EMITIDA', 'VIGENTE'))""";

    /** Cantidad enviada hacia la ubicación del saldo {@code i} que aún no se recibe. */
    static final String EN_TRANSITO = """
            (select coalesce(sum(d.cantidad), 0)
               from detalle_transferencia d
               join transferencia t on t.transferencia_id = d.transferencia_id
              where d.producto_id = i.producto_id
                and t.destino_id = i.ubicacion_id
                and t.estado = 'ENVIADA')""";

    static final String SELECT_SALDO = """
            select i.inventario_id, p.producto_id, p.sku, p.nombre, p.serializado, p.activo,
                   u.ubicacion_id, u.nombre as ubicacion, u.tipo,
                   i.cantidad_fisica, i.cantidad_reservada, %s as asignada_offline, %s as en_transito
              from inventario i
              join producto p on p.producto_id = i.producto_id
              join ubicacion u on u.ubicacion_id = i.ubicacion_id
            """.formatted(ASIGNADA_OFFLINE, EN_TRANSITO);

    private final JdbcClient jdbc;

    OperacionesStock(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Suma stock en una ubicación; crea el saldo si el producto no estaba ahí. */
    void sumar(Long productoId, Long ubicacionId, int cantidad) {
        jdbc.sql("""
                insert into inventario (producto_id, ubicacion_id, cantidad_fisica) values (?, ?, ?)
                on conflict (producto_id, ubicacion_id)
                do update set cantidad_fisica = inventario.cantidad_fisica + excluded.cantidad_fisica,
                              actualizado_en = now()
                """).params(productoId, ubicacionId, cantidad).update();
    }

    /**
     * Resta stock solo si el disponible alcanza (actualización condicional, informe 10.3). Con dos
     * operaciones simultáneas, PostgreSQL vuelve a evaluar la condición al obtener el bloqueo de la fila.
     *
     * @throws ErrorNegocio 409 si no hay disponible suficiente
     */
    void restar(ProductoResumen producto, UbicacionResponse ubicacion, int cantidad) {
        int actualizados = jdbc.sql("""
                update inventario i
                   set cantidad_fisica = i.cantidad_fisica - :cantidad, actualizado_en = now()
                 where i.producto_id = :producto and i.ubicacion_id = :ubicacion
                   and i.cantidad_fisica - i.cantidad_reservada - %s >= :cantidad
                """.formatted(ASIGNADA_OFFLINE))
                .param("cantidad", cantidad).param("producto", producto.id()).param("ubicacion", ubicacion.id())
                .update();
        if (actualizados == 0) {
            throw sinStock(producto, ubicacion, disponible(producto.id(), ubicacion.id()), cantidad);
        }
    }

    /**
     * Aparta stock para un pedido web (HU-05) solo si el disponible alcanza: misma actualización
     * condicional que {@link #restar}, pero sube lo reservado en vez de bajar lo físico.
     *
     * @return {@code false} si en esa ubicación no alcanza (no cambia nada)
     */
    boolean reservar(Long productoId, Long ubicacionId, int cantidad) {
        return jdbc.sql("""
                update inventario i
                   set cantidad_reservada = i.cantidad_reservada + :cantidad, actualizado_en = now()
                 where i.producto_id = :producto and i.ubicacion_id = :ubicacion
                   and i.cantidad_fisica - i.cantidad_reservada - %s >= :cantidad
                """.formatted(ASIGNADA_OFFLINE))
                .param("cantidad", cantidad).param("producto", productoId).param("ubicacion", ubicacionId)
                .update() == 1;
    }

    /** Devuelve al disponible lo que una reserva tenía apartado. */
    void liberarReserva(Long productoId, Long ubicacionId, int cantidad) {
        jdbc.sql("""
                update inventario set cantidad_reservada = cantidad_reservada - ?, actualizado_en = now()
                 where producto_id = ? and ubicacion_id = ?
                """).params(cantidad, productoId, ubicacionId).update();
    }

    /**
     * Convierte lo reservado en venta (HU-10): el stock sale de verdad. Baja lo físico y lo reservado a la
     * vez, así el disponible no cambia (ya estaba descontado al reservar).
     */
    void consumirReserva(Long productoId, Long ubicacionId, int cantidad) {
        int actualizados = jdbc.sql("""
                update inventario
                   set cantidad_fisica = cantidad_fisica - :cantidad,
                       cantidad_reservada = cantidad_reservada - :cantidad, actualizado_en = now()
                 where producto_id = :producto and ubicacion_id = :ubicacion and cantidad_reservada >= :cantidad
                """).param("cantidad", cantidad).param("producto", productoId).param("ubicacion", ubicacionId).update();
        if (actualizados == 0) {
            throw new IllegalStateException("La reserva de " + productoId + " en " + ubicacionId + " no cuadra con el saldo.");
        }
    }

    /**
     * Bloquea hasta {@code cantidad} unidades disponibles cualesquiera de un producto en una ubicación.
     * Las que otra transacción ya tiene bloqueadas se saltan (SKIP LOCKED): así dos compras simultáneas
     * no esperan por la misma unidad, cada una toma otra o se queda sin unidades.
     */
    List<Long> bloquearUnidadesLibres(Long productoId, Long ubicacionId, int cantidad) {
        return jdbc.sql("""
                select unidad_id from unidad_serializada
                 where producto_id = ? and ubicacion_id = ? and estado = 'DISPONIBLE'
                 order by unidad_id
                 limit ?
                 for update skip locked
                """).params(productoId, ubicacionId, cantidad).query(Long.class).list();
    }

    /** Ubicaciones de donde se reserva una compra web: primero bodega, después tienda. */
    List<UbicacionResponse> ubicacionesParaVentaWeb() {
        return jdbc.sql("""
                select ubicacion_id, nombre, tipo from ubicacion
                 order by case tipo when 'BODEGA' then 0 else 1 end, ubicacion_id
                """).query((rs, n) -> new UbicacionResponse(rs.getLong(1), rs.getString(2), rs.getString(3))).list();
    }

    /** Disponible actual (0 si el producto no tiene saldo en esa ubicación). */
    int disponible(Long productoId, Long ubicacionId) {
        return saldoOpcional(productoId, ubicacionId).map(SaldoResponse::disponible).orElse(0);
    }

    /**
     * Bloquea (FOR UPDATE) las unidades indicadas que estén disponibles en la ubicación, para que
     * nadie más las mueva en paralelo.
     *
     * @return número de serie → id de la unidad
     * @throws ErrorNegocio 409 si alguna no está disponible ahí
     */
    Map<String, Long> bloquearUnidadesDisponibles(Long productoId, UbicacionResponse ubicacion, List<String> series) {
        Map<String, Long> unidades = new LinkedHashMap<>();
        jdbc.sql("""
                select numero_serie, unidad_id from unidad_serializada
                 where producto_id = :producto and ubicacion_id = :ubicacion
                   and estado = 'DISPONIBLE' and numero_serie in (:series)
                 order by numero_serie
                 for update
                """)
                .param("producto", productoId).param("ubicacion", ubicacion.id()).param("series", series)
                .query(rs -> {
                    unidades.put(rs.getString(1), rs.getLong(2));
                });
        List<String> faltantes = series.stream().filter(serie -> !unidades.containsKey(serie)).toList();
        if (!faltantes.isEmpty()) {
            throw ErrorNegocio.conflicto("unidad-no-disponible", "Estas unidades no están disponibles en "
                    + ubicacion.nombre() + ": " + String.join(", ", faltantes) + ".");
        }
        return unidades;
    }

    void cambiarUnidades(Iterable<Long> unidades, String estado, Long ubicacionId) {
        jdbc.sql("update unidad_serializada set estado = :estado, ubicacion_id = :ubicacion where unidad_id in (:unidades)")
                .param("estado", estado).param("ubicacion", ubicacionId).param("unidades", unidades).update();
    }

    /** Agrega un registro al historial inmutable de movimientos. */
    Long movimiento(Long productoId, Long ubicacionId, Long unidadId, String tipo, int cantidad, String motivo,
            String referencia, Long usuarioId) {
        return jdbc.sql("""
                insert into movimiento_inventario
                       (producto_id, ubicacion_id, unidad_id, tipo, cantidad, motivo, referencia, usuario_id)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                returning movimiento_id
                """)
                .params(productoId, ubicacionId, unidadId, tipo, cantidad, motivo, referencia, usuarioId)
                .query(Long.class).single();
    }

    SaldoResponse saldo(Long productoId, Long ubicacionId) {
        return saldoOpcional(productoId, ubicacionId).orElseThrow();
    }

    private java.util.Optional<SaldoResponse> saldoOpcional(Long productoId, Long ubicacionId) {
        return jdbc.sql(SELECT_SALDO + " where i.producto_id = ? and i.ubicacion_id = ?")
                .params(productoId, ubicacionId).query((rs, n) -> saldoDesde(rs)).optional();
    }

    ProductoResumen producto(Long id) {
        return jdbc.sql("select producto_id, sku, nombre, serializado, activo from producto where producto_id = ?")
                .param(id)
                .query((rs, n) -> new ProductoResumen(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getBoolean(4), rs.getBoolean(5)))
                .optional()
                .orElseThrow(() -> ErrorNegocio.datoInvalido("producto-inexistente", "No existe el producto " + id + "."));
    }

    UbicacionResponse ubicacion(Long id) {
        return jdbc.sql("select ubicacion_id, nombre, tipo from ubicacion where ubicacion_id = ?")
                .param(id)
                .query((rs, n) -> new UbicacionResponse(rs.getLong(1), rs.getString(2), rs.getString(3)))
                .optional()
                .orElseThrow(() -> ErrorNegocio.datoInvalido("ubicacion-inexistente", "No existe la ubicación " + id + "."));
    }

    /** Productos serializados: una unidad por número de serie. Los demás: la cantidad indicada. */
    static int cantidad(ProductoResumen producto, Integer cantidad, List<String> series) {
        if (producto.serializado()) {
            if (series.isEmpty()) {
                throw ErrorNegocio.datoInvalido("series-obligatorias", "El producto " + producto.sku()
                        + " se controla por número de serie: indica cada número de serie.");
            }
            if (cantidad != null && cantidad != series.size()) {
                throw ErrorNegocio.datoInvalido("cantidad-no-coincide",
                        "La cantidad debe coincidir con los números de serie indicados (" + series.size() + ").");
            }
            return series.size();
        }
        if (!series.isEmpty()) {
            throw ErrorNegocio.datoInvalido("sin-numero-serie", "El producto " + producto.sku()
                    + " no se controla por número de serie: indica solo la cantidad.");
        }
        if (cantidad == null) {
            throw ErrorNegocio.datoInvalido("cantidad-obligatoria", "Indica la cantidad de " + producto.sku() + ".");
        }
        return cantidad;
    }

    /** Números de serie sin espacios sobrantes; uno repetido es un error. */
    static List<String> series(List<String> numerosSerie) {
        if (numerosSerie == null) {
            return List.of();
        }
        Set<String> unicas = new LinkedHashSet<>();
        for (String serie : numerosSerie) {
            if (!unicas.add(serie.trim())) {
                throw ErrorNegocio.datoInvalido("serie-repetida", "El número de serie " + serie.trim() + " está repetido.");
            }
        }
        return List.copyOf(unicas);
    }

    static ErrorNegocio sinStock(ProductoResumen producto, UbicacionResponse ubicacion, int disponible, int pedido) {
        return ErrorNegocio.conflicto("stock-insuficiente", "Stock disponible insuficiente de " + producto.sku()
                + " en " + ubicacion.nombre() + ": hay " + disponible + " y se pidieron " + pedido + ".");
    }

    static SaldoResponse saldoDesde(ResultSet rs) throws SQLException {
        int fisica = rs.getInt("cantidad_fisica");
        int reservada = rs.getInt("cantidad_reservada");
        int offline = rs.getInt("asignada_offline");
        return new SaldoResponse(rs.getLong("inventario_id"),
                new ProductoResumen(rs.getLong("producto_id"), rs.getString("sku"), rs.getString("nombre"),
                        rs.getBoolean("serializado"), rs.getBoolean("activo")),
                new UbicacionResponse(rs.getLong("ubicacion_id"), rs.getString("ubicacion"), rs.getString("tipo")),
                fisica, reservada, offline, Math.max(fisica - reservada - offline, 0), rs.getInt("en_transito"));
    }
}
