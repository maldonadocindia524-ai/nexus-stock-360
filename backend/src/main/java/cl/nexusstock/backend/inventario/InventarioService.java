package cl.nexusstock.backend.inventario;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cl.nexusstock.backend.auditoria.AuditoriaService;
import cl.nexusstock.backend.catalogo.CatalogoDtos.PaginaResponse;
import cl.nexusstock.backend.comun.ErrorNegocio;
import cl.nexusstock.backend.inventario.InventarioDtos.MovimientoRequest;
import cl.nexusstock.backend.inventario.InventarioDtos.MovimientoResponse;
import cl.nexusstock.backend.inventario.InventarioDtos.ProductoResumen;
import cl.nexusstock.backend.inventario.InventarioDtos.RegistroResponse;
import cl.nexusstock.backend.inventario.InventarioDtos.SaldoResponse;
import cl.nexusstock.backend.inventario.InventarioDtos.TipoMovimientoManual;
import cl.nexusstock.backend.inventario.InventarioDtos.UbicacionResponse;
import cl.nexusstock.backend.inventario.InventarioDtos.UnidadResponse;

/**
 * Saldos y movimientos de inventario (HU-03, RF-05 y RF-15).
 *
 * <ul>
 *   <li>Todo cambio de stock deja un movimiento inmutable y su auditoría en la misma transacción.</li>
 *   <li>Restar stock es una actualización condicional: solo ocurre si el disponible alcanza. Con dos
 *       operaciones simultáneas, PostgreSQL vuelve a evaluar la condición y una de ellas no se aplica
 *       (informe, sección 10.3).</li>
 *   <li>Los productos serializados se mueven por unidad: cada número de serie es un movimiento.</li>
 * </ul>
 */
@Service
public class InventarioService {

    static final int TAMANO_MAXIMO_PAGINA = 100;

    /** Cantidad apartada en cupos offline abiertos de los POS de la ubicación del saldo {@code i}. */
    static final String ASIGNADA_OFFLINE = """
            (select coalesce(sum(a.cantidad_autorizada - a.cantidad_usada), 0)
               from asignacion_offline a
               join autorizacion_offline z on z.autorizacion_id = a.autorizacion_id
               join dispositivo_pos d on d.dispositivo_id = z.dispositivo_id
              where a.producto_id = i.producto_id
                and d.ubicacion_id = i.ubicacion_id
                and z.estado in ('EMITIDA', 'VIGENTE'))""";

    private static final String SELECT_SALDO = """
            select i.inventario_id, p.producto_id, p.sku, p.nombre, p.serializado, p.activo,
                   u.ubicacion_id, u.nombre as ubicacion, u.tipo,
                   i.cantidad_fisica, i.cantidad_reservada, %s as asignada_offline
              from inventario i
              join producto p on p.producto_id = i.producto_id
              join ubicacion u on u.ubicacion_id = i.ubicacion_id
            """.formatted(ASIGNADA_OFFLINE);

    private static final String FILTRO_SALDOS = """
             where (cast(:ubicacionId as bigint) is null or i.ubicacion_id = :ubicacionId)
               and (cast(:patron as text) is null
                    or lower(p.sku) like lower(:patron)
                    or lower(unaccent(p.nombre)) like lower(unaccent(:patron)))
            """;

    private final JdbcClient jdbc;
    private final AuditoriaService auditoria;

    public InventarioService(JdbcClient jdbc, AuditoriaService auditoria) {
        this.jdbc = jdbc;
        this.auditoria = auditoria;
    }

    @Transactional(readOnly = true)
    public List<UbicacionResponse> ubicaciones() {
        return jdbc.sql("select ubicacion_id, nombre, tipo from ubicacion order by nombre")
                .query((rs, n) -> new UbicacionResponse(rs.getLong(1), rs.getString(2), rs.getString(3)))
                .list();
    }

    /** Saldos por producto y ubicación, ordenados por nombre de producto. */
    @Transactional(readOnly = true)
    public PaginaResponse<SaldoResponse> saldos(String texto, Long ubicacionId, int pagina, int tamano) {
        int tamanoReal = Math.clamp(tamano, 1, TAMANO_MAXIMO_PAGINA);
        int paginaReal = Math.max(pagina, 0);
        String patron = patron(texto);
        long total = jdbc.sql("select count(*) from inventario i join producto p on p.producto_id = i.producto_id"
                        + FILTRO_SALDOS)
                .param("ubicacionId", ubicacionId).param("patron", patron)
                .query(Long.class).single();
        List<SaldoResponse> contenido = jdbc.sql(SELECT_SALDO + FILTRO_SALDOS
                        + " order by p.nombre, u.nombre limit :limite offset :desde")
                .param("ubicacionId", ubicacionId).param("patron", patron)
                .param("limite", tamanoReal).param("desde", (long) paginaReal * tamanoReal)
                .query((rs, n) -> saldoDesde(rs)).list();
        return new PaginaResponse<>(contenido, paginaReal, tamanoReal, total, (int) Math.ceilDiv(total, tamanoReal));
    }

    /** Unidades con número de serie disponibles de un producto en una ubicación. */
    @Transactional(readOnly = true)
    public List<UnidadResponse> unidadesDisponibles(Long productoId, Long ubicacionId) {
        return jdbc.sql("""
                select unidad_id, numero_serie, estado from unidad_serializada
                 where producto_id = ? and ubicacion_id = ? and estado = 'DISPONIBLE'
                 order by numero_serie
                """)
                .params(productoId, ubicacionId)
                .query((rs, n) -> new UnidadResponse(rs.getLong(1), rs.getString(2), rs.getString(3))).list();
    }

    /** Historial de movimientos, del más reciente al más antiguo. */
    @Transactional(readOnly = true)
    public PaginaResponse<MovimientoResponse> movimientos(Long productoId, Long ubicacionId, int pagina, int tamano) {
        int tamanoReal = Math.clamp(tamano, 1, TAMANO_MAXIMO_PAGINA);
        int paginaReal = Math.max(pagina, 0);
        String filtro = """
                 where (cast(:productoId as bigint) is null or m.producto_id = :productoId)
                   and (cast(:ubicacionId as bigint) is null or m.ubicacion_id = :ubicacionId)
                """;
        long total = jdbc.sql("select count(*) from movimiento_inventario m" + filtro)
                .param("productoId", productoId).param("ubicacionId", ubicacionId)
                .query(Long.class).single();
        List<MovimientoResponse> contenido = jdbc.sql("""
                select m.movimiento_id, m.creado_en, m.tipo, p.producto_id, p.sku, p.nombre,
                       u.ubicacion_id, u.nombre, s.numero_serie, m.cantidad, m.motivo, m.referencia, us.nombre
                  from movimiento_inventario m
                  join producto p on p.producto_id = m.producto_id
                  join ubicacion u on u.ubicacion_id = m.ubicacion_id
                  join usuario us on us.usuario_id = m.usuario_id
                  left join unidad_serializada s on s.unidad_id = m.unidad_id
                """ + filtro + " order by m.creado_en desc, m.movimiento_id desc limit :limite offset :desde")
                .param("productoId", productoId).param("ubicacionId", ubicacionId)
                .param("limite", tamanoReal).param("desde", (long) paginaReal * tamanoReal)
                .query((rs, n) -> new MovimientoResponse(rs.getLong(1), rs.getTimestamp(2).toInstant(),
                        rs.getString(3), rs.getLong(4), rs.getString(5), rs.getString(6), rs.getLong(7),
                        rs.getString(8), rs.getString(9), rs.getInt(10), rs.getString(11), rs.getString(12),
                        rs.getString(13)))
                .list();
        return new PaginaResponse<>(contenido, paginaReal, tamanoReal, total, (int) Math.ceilDiv(total, tamanoReal));
    }

    /**
     * Registra una recepción, salida o ajuste.
     *
     * @param puedeAjustar si quien registra es supervisión o administración (los únicos que ajustan)
     */
    @Transactional
    public RegistroResponse registrar(MovimientoRequest datos, Long usuarioId, boolean puedeAjustar) {
        TipoMovimientoManual tipo = datos.tipo();
        if (tipo.esAjuste() && !puedeAjustar) {
            throw ErrorNegocio.sinPermiso("Solo supervisión o administración pueden ajustar el inventario.");
        }
        ProductoResumen producto = producto(datos.productoId());
        UbicacionResponse ubicacion = ubicacion(datos.ubicacionId());
        String motivo = textoOpcional(datos.motivo());
        String referencia = textoOpcional(datos.referencia());
        if (tipo != TipoMovimientoManual.ENTRADA && motivo == null) {
            throw ErrorNegocio.datoInvalido("motivo-obligatorio", "Indica el motivo de la salida o del ajuste.");
        }
        if (tipo.sumaStock() && !producto.activo()) {
            throw ErrorNegocio.datoInvalido("producto-desactivado",
                    "El producto " + producto.sku() + " está desactivado: no se le puede ingresar stock.");
        }
        List<String> series = series(datos.numerosSerie());
        int cantidad = cantidad(producto, datos.cantidad(), series);

        List<Long> movimientos = tipo.sumaStock()
                ? sumar(producto, ubicacion, cantidad, series, tipo, motivo, referencia, usuarioId)
                : restar(producto, ubicacion, cantidad, series, tipo, motivo, referencia, usuarioId);

        SaldoResponse saldo = saldo(producto.id(), ubicacion.id());
        Map<String, String> detalle = new LinkedHashMap<>();
        detalle.put("sku", producto.sku());
        detalle.put("ubicacion", ubicacion.nombre());
        detalle.put("cantidad", Integer.toString(cantidad));
        detalle.put("saldoFisico", Integer.toString(saldo.fisica()));
        if (motivo != null) {
            detalle.put("motivo", motivo);
        }
        if (referencia != null) {
            detalle.put("referencia", referencia);
        }
        if (!series.isEmpty()) {
            detalle.put("numerosSerie", String.join(", ", series));
        }
        auditoria.registrar(usuarioId, "INVENTARIO_" + tipo.name(), "inventario", saldo.id().toString(), detalle);
        return new RegistroResponse(movimientos, saldo);
    }

    private List<Long> sumar(ProductoResumen producto, UbicacionResponse ubicacion, int cantidad, List<String> series,
            TipoMovimientoManual tipo, String motivo, String referencia, Long usuarioId) {
        if (producto.serializado()) {
            List<String> existentes = jdbc.sql("select numero_serie from unidad_serializada where numero_serie in (:series)")
                    .param("series", series).query(String.class).list();
            if (!existentes.isEmpty()) {
                throw ErrorNegocio.conflicto("serie-existente",
                        "Estos números de serie ya están registrados: " + String.join(", ", existentes) + ".");
            }
        }
        jdbc.sql("""
                insert into inventario (producto_id, ubicacion_id, cantidad_fisica) values (?, ?, ?)
                on conflict (producto_id, ubicacion_id)
                do update set cantidad_fisica = inventario.cantidad_fisica + excluded.cantidad_fisica,
                              actualizado_en = now()
                """).params(producto.id(), ubicacion.id(), cantidad).update();

        if (!producto.serializado()) {
            return List.of(movimiento(producto.id(), ubicacion.id(), null, tipo, cantidad, motivo, referencia, usuarioId));
        }
        List<Long> movimientos = new ArrayList<>();
        for (String serie : series) {
            Long unidadId = jdbc.sql("""
                    insert into unidad_serializada (producto_id, ubicacion_id, numero_serie) values (?, ?, ?)
                    returning unidad_id
                    """).params(producto.id(), ubicacion.id(), serie).query(Long.class).single();
            movimientos.add(movimiento(producto.id(), ubicacion.id(), unidadId, tipo, 1, motivo, referencia, usuarioId));
        }
        return movimientos;
    }

    private List<Long> restar(ProductoResumen producto, UbicacionResponse ubicacion, int cantidad, List<String> series,
            TipoMovimientoManual tipo, String motivo, String referencia, Long usuarioId) {
        Map<String, Long> unidades = new LinkedHashMap<>();
        if (producto.serializado()) {
            jdbc.sql("""
                    select numero_serie, unidad_id from unidad_serializada
                     where producto_id = :producto and ubicacion_id = :ubicacion
                       and estado = 'DISPONIBLE' and numero_serie in (:series)
                     order by numero_serie
                     for update
                    """)
                    .param("producto", producto.id()).param("ubicacion", ubicacion.id()).param("series", series)
                    .query(rs -> {
                        unidades.put(rs.getString(1), rs.getLong(2));
                    });
            List<String> faltantes = series.stream().filter(serie -> !unidades.containsKey(serie)).toList();
            if (!faltantes.isEmpty()) {
                throw ErrorNegocio.conflicto("unidad-no-disponible", "Estas unidades no están disponibles en "
                        + ubicacion.nombre() + ": " + String.join(", ", faltantes) + ".");
            }
        }

        int actualizados = jdbc.sql("""
                update inventario i
                   set cantidad_fisica = i.cantidad_fisica - :cantidad, actualizado_en = now()
                 where i.producto_id = :producto and i.ubicacion_id = :ubicacion
                   and i.cantidad_fisica - i.cantidad_reservada - %s >= :cantidad
                """.formatted(ASIGNADA_OFFLINE))
                .param("cantidad", cantidad).param("producto", producto.id()).param("ubicacion", ubicacion.id())
                .update();
        if (actualizados == 0) {
            int disponible = jdbc.sql(SELECT_SALDO + " where i.producto_id = ? and i.ubicacion_id = ?")
                    .params(producto.id(), ubicacion.id()).query((rs, n) -> saldoDesde(rs)).optional()
                    .map(SaldoResponse::disponible).orElse(0);
            throw ErrorNegocio.conflicto("stock-insuficiente", "Stock disponible insuficiente en " + ubicacion.nombre()
                    + ": hay " + disponible + " y se pidieron " + cantidad + ".");
        }

        if (!producto.serializado()) {
            return List.of(movimiento(producto.id(), ubicacion.id(), null, tipo, cantidad, motivo, referencia, usuarioId));
        }
        jdbc.sql("update unidad_serializada set estado = 'BAJA' where unidad_id in (:unidades)")
                .param("unidades", unidades.values()).update();
        List<Long> movimientos = new ArrayList<>();
        for (Long unidadId : unidades.values()) {
            movimientos.add(movimiento(producto.id(), ubicacion.id(), unidadId, tipo, 1, motivo, referencia, usuarioId));
        }
        return movimientos;
    }

    private Long movimiento(Long productoId, Long ubicacionId, Long unidadId, TipoMovimientoManual tipo, int cantidad,
            String motivo, String referencia, Long usuarioId) {
        return jdbc.sql("""
                insert into movimiento_inventario
                       (producto_id, ubicacion_id, unidad_id, tipo, cantidad, motivo, referencia, usuario_id)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                returning movimiento_id
                """)
                .params(productoId, ubicacionId, unidadId, tipo.name(), cantidad, motivo, referencia, usuarioId)
                .query(Long.class).single();
    }

    private SaldoResponse saldo(Long productoId, Long ubicacionId) {
        return jdbc.sql(SELECT_SALDO + " where i.producto_id = ? and i.ubicacion_id = ?")
                .params(productoId, ubicacionId).query((rs, n) -> saldoDesde(rs)).single();
    }

    private ProductoResumen producto(Long id) {
        return jdbc.sql("select producto_id, sku, nombre, serializado, activo from producto where producto_id = ?")
                .param(id)
                .query((rs, n) -> new ProductoResumen(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getBoolean(4), rs.getBoolean(5)))
                .optional()
                .orElseThrow(() -> ErrorNegocio.datoInvalido("producto-inexistente", "No existe el producto " + id + "."));
    }

    private UbicacionResponse ubicacion(Long id) {
        return jdbc.sql("select ubicacion_id, nombre, tipo from ubicacion where ubicacion_id = ?")
                .param(id)
                .query((rs, n) -> new UbicacionResponse(rs.getLong(1), rs.getString(2), rs.getString(3)))
                .optional()
                .orElseThrow(() -> ErrorNegocio.datoInvalido("ubicacion-inexistente", "No existe la ubicación " + id + "."));
    }

    /** Productos serializados: una unidad por número de serie. Los demás: la cantidad indicada. */
    private static int cantidad(ProductoResumen producto, Integer cantidad, List<String> series) {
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
            throw ErrorNegocio.datoInvalido("cantidad-obligatoria", "Indica la cantidad.");
        }
        return cantidad;
    }

    private static List<String> series(List<String> numerosSerie) {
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

    private static String textoOpcional(String texto) {
        return texto == null || texto.isBlank() ? null : texto.trim();
    }

    /** Patrón LIKE para buscar dentro del texto; los comodines que escriba el usuario se tratan como texto. */
    private static String patron(String texto) {
        if (texto == null || texto.isBlank()) {
            return null;
        }
        String escapado = texto.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escapado + "%";
    }

    private static SaldoResponse saldoDesde(ResultSet rs) throws SQLException {
        int fisica = rs.getInt("cantidad_fisica");
        int reservada = rs.getInt("cantidad_reservada");
        int offline = rs.getInt("asignada_offline");
        return new SaldoResponse(rs.getLong("inventario_id"),
                new ProductoResumen(rs.getLong("producto_id"), rs.getString("sku"), rs.getString("nombre"),
                        rs.getBoolean("serializado"), rs.getBoolean("activo")),
                new UbicacionResponse(rs.getLong("ubicacion_id"), rs.getString("ubicacion"), rs.getString("tipo")),
                fisica, reservada, offline, Math.max(fisica - reservada - offline, 0));
    }
}
