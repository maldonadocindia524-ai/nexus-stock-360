package cl.nexusstock.backend.inventario;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
 * Saldos y movimientos manuales de inventario (HU-03, RF-05 y RF-15).
 *
 * <ul>
 *   <li>Todo cambio de stock deja un movimiento inmutable y su auditoría en la misma transacción.</li>
 *   <li>Restar stock es una actualización condicional: solo ocurre si el disponible alcanza
 *       (ver {@link OperacionesStock#restar}).</li>
 *   <li>Los productos serializados se mueven por unidad: cada número de serie es un movimiento.</li>
 * </ul>
 */
@Service
public class InventarioService {

    static final int TAMANO_MAXIMO_PAGINA = 100;

    private static final String FILTRO_SALDOS = """
             where (cast(:ubicacionId as bigint) is null or i.ubicacion_id = :ubicacionId)
               and (cast(:patron as text) is null
                    or lower(p.sku) like lower(:patron)
                    or lower(unaccent(p.nombre)) like lower(unaccent(:patron)))
            """;

    private final JdbcClient jdbc;
    private final OperacionesStock stock;
    private final AuditoriaService auditoria;

    public InventarioService(JdbcClient jdbc, OperacionesStock stock, AuditoriaService auditoria) {
        this.jdbc = jdbc;
        this.stock = stock;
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
        List<SaldoResponse> contenido = jdbc.sql(OperacionesStock.SELECT_SALDO + FILTRO_SALDOS
                        + " order by p.nombre, u.nombre limit :limite offset :desde")
                .param("ubicacionId", ubicacionId).param("patron", patron)
                .param("limite", tamanoReal).param("desde", (long) paginaReal * tamanoReal)
                .query((rs, n) -> OperacionesStock.saldoDesde(rs)).list();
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
        ProductoResumen producto = stock.producto(datos.productoId());
        UbicacionResponse ubicacion = stock.ubicacion(datos.ubicacionId());
        String motivo = textoOpcional(datos.motivo());
        String referencia = textoOpcional(datos.referencia());
        if (tipo != TipoMovimientoManual.ENTRADA && motivo == null) {
            throw ErrorNegocio.datoInvalido("motivo-obligatorio", "Indica el motivo de la salida o del ajuste.");
        }
        if (tipo.sumaStock() && !producto.activo()) {
            throw ErrorNegocio.datoInvalido("producto-desactivado",
                    "El producto " + producto.sku() + " está desactivado: no se le puede ingresar stock.");
        }
        List<String> series = OperacionesStock.series(datos.numerosSerie());
        int cantidad = OperacionesStock.cantidad(producto, datos.cantidad(), series);

        List<Long> movimientos = tipo.sumaStock()
                ? sumar(producto, ubicacion, cantidad, series, tipo, motivo, referencia, usuarioId)
                : restar(producto, ubicacion, cantidad, series, tipo, motivo, referencia, usuarioId);

        SaldoResponse saldo = stock.saldo(producto.id(), ubicacion.id());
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
        stock.sumar(producto.id(), ubicacion.id(), cantidad);

        if (!producto.serializado()) {
            return List.of(stock.movimiento(producto.id(), ubicacion.id(), null, tipo.name(), cantidad, motivo,
                    referencia, usuarioId));
        }
        List<Long> movimientos = new ArrayList<>();
        for (String serie : series) {
            Long unidadId = jdbc.sql("""
                    insert into unidad_serializada (producto_id, ubicacion_id, numero_serie) values (?, ?, ?)
                    returning unidad_id
                    """).params(producto.id(), ubicacion.id(), serie).query(Long.class).single();
            movimientos.add(stock.movimiento(producto.id(), ubicacion.id(), unidadId, tipo.name(), 1, motivo,
                    referencia, usuarioId));
        }
        return movimientos;
    }

    private List<Long> restar(ProductoResumen producto, UbicacionResponse ubicacion, int cantidad, List<String> series,
            TipoMovimientoManual tipo, String motivo, String referencia, Long usuarioId) {
        Map<String, Long> unidades = producto.serializado()
                ? stock.bloquearUnidadesDisponibles(producto.id(), ubicacion, series)
                : Map.of();
        stock.restar(producto, ubicacion, cantidad);

        if (!producto.serializado()) {
            return List.of(stock.movimiento(producto.id(), ubicacion.id(), null, tipo.name(), cantidad, motivo,
                    referencia, usuarioId));
        }
        stock.cambiarUnidades(unidades.values(), "BAJA", ubicacion.id());
        List<Long> movimientos = new ArrayList<>();
        for (Long unidadId : unidades.values()) {
            movimientos.add(stock.movimiento(producto.id(), ubicacion.id(), unidadId, tipo.name(), 1, motivo,
                    referencia, usuarioId));
        }
        return movimientos;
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
}
