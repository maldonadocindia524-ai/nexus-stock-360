package cl.nexusstock.backend.inventario;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cl.nexusstock.backend.auditoria.AuditoriaService;
import cl.nexusstock.backend.catalogo.CatalogoDtos.PaginaResponse;
import cl.nexusstock.backend.comun.ErrorNegocio;
import cl.nexusstock.backend.inventario.InventarioDtos.ProductoResumen;
import cl.nexusstock.backend.inventario.InventarioDtos.UbicacionResponse;
import cl.nexusstock.backend.inventario.VentaDtos.Canal;
import cl.nexusstock.backend.inventario.VentaDtos.DispositivoResponse;
import cl.nexusstock.backend.inventario.VentaDtos.EstadoVenta;
import cl.nexusstock.backend.inventario.VentaDtos.LineaVentaRequest;
import cl.nexusstock.backend.inventario.VentaDtos.LineaVentaResponse;
import cl.nexusstock.backend.inventario.VentaDtos.VentaRequest;
import cl.nexusstock.backend.inventario.VentaDtos.VentaResponse;

/**
 * Venta presencial en el POS con comprobante interno (HU-09, RF-09; informe, secciones 7.4 y 10.3).
 *
 * <ul>
 *   <li>El vendedor arma la venta en un POS: el stock de la ubicación del POS queda <b>apartado</b> con la
 *       misma actualización condicional que la reserva web, así ningún otro canal puede tomarlo mientras
 *       se cobra. Si algún producto no alcanza, no se aparta nada.</li>
 *   <li>Se cobra con el pago simulado (HU-10). Al aprobarse, {@link Ventas#confirmarVentaPos} descuenta
 *       el stock y registra el movimiento de venta.</li>
 *   <li>Una venta pendiente sin pago en curso se puede anular: el stock apartado vuelve al disponible.</li>
 * </ul>
 */
@Service
public class VentaService {

    private static final String ENTIDAD = "venta";

    private final JdbcClient jdbc;
    private final OperacionesStock stock;
    private final AuditoriaService auditoria;

    public VentaService(JdbcClient jdbc, OperacionesStock stock, AuditoriaService auditoria) {
        this.jdbc = jdbc;
        this.stock = stock;
        this.auditoria = auditoria;
    }

    /** Puntos de venta activos. */
    @Transactional(readOnly = true)
    public List<DispositivoResponse> dispositivos() {
        return jdbc.sql("""
                select d.dispositivo_id, d.nombre, u.ubicacion_id, u.nombre, u.tipo
                  from dispositivo_pos d join ubicacion u on u.ubicacion_id = d.ubicacion_id
                 where d.activo order by d.nombre
                """).query((rs, n) -> new DispositivoResponse(rs.getLong(1), rs.getString(2),
                        new UbicacionResponse(rs.getLong(3), rs.getString(4), rs.getString(5)))).list();
    }

    /** Crea la venta pendiente de pago y aparta todo su stock en la ubicación del POS, o no crea nada. */
    @Transactional
    public VentaResponse crear(VentaRequest datos, Long vendedorId) {
        DispositivoResponse pos = dispositivo(datos.dispositivoId());
        UbicacionResponse ubicacion = pos.ubicacion();

        record Linea(ProductoResumen producto, int cantidad, List<String> series, BigDecimal precio) {
        }
        List<Linea> lineas = new ArrayList<>();
        Set<Long> productos = new HashSet<>();
        for (LineaVentaRequest linea : datos.lineas()) {
            ProductoResumen producto = stock.producto(linea.productoId());
            if (!productos.add(producto.id())) {
                throw ErrorNegocio.datoInvalido("producto-repetido",
                        "El producto " + producto.nombre() + " está dos veces: indícalo en una sola línea.");
            }
            if (!producto.activo()) {
                throw ErrorNegocio.datoInvalido("producto-inactivo", producto.nombre() + " ya no está a la venta.");
            }
            List<String> series = OperacionesStock.series(linea.numerosSerie());
            int cantidad = OperacionesStock.cantidad(producto, linea.cantidad(), series);
            lineas.add(new Linea(producto, cantidad, series, precio(producto.id())));
        }
        // Mismo orden de bloqueo que los pedidos web: dos ventas con los mismos productos no se cruzan.
        lineas.sort(Comparator.comparing(l -> l.producto().id()));

        BigDecimal total = lineas.stream().map(l -> l.precio().multiply(BigDecimal.valueOf(l.cantidad())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        Long id = jdbc.sql("""
                insert into venta (usuario_id, dispositivo_id, canal, estado, total)
                values (?, ?, 'POS', 'PENDIENTE_PAGO', ?) returning venta_id
                """).params(vendedorId, pos.id(), total).query(Long.class).single();

        Map<String, String> detalle = new LinkedHashMap<>();
        detalle.put("pos", pos.nombre());
        for (Linea linea : lineas) {
            ProductoResumen producto = linea.producto();
            Map<String, Long> unidades = producto.serializado()
                    ? stock.bloquearUnidadesDisponibles(producto.id(), ubicacion, linea.series())
                    : Map.of();
            if (!stock.reservar(producto.id(), ubicacion.id(), linea.cantidad())) {
                throw OperacionesStock.sinStock(producto, ubicacion, stock.disponible(producto.id(), ubicacion.id()),
                        linea.cantidad());
            }
            if (producto.serializado()) {
                stock.cambiarUnidades(unidades.values(), "RESERVADA", ubicacion.id());
                for (Long unidad : unidades.values()) {
                    insertarDetalle(id, producto.id(), unidad, 1, linea.precio());
                }
                detalle.put(producto.sku(), String.join(", ", unidades.keySet()));
            } else {
                insertarDetalle(id, producto.id(), null, linea.cantidad(), linea.precio());
                detalle.put(producto.sku(), String.valueOf(linea.cantidad()));
            }
        }
        auditoria.registrar(vendedorId, "VENTA_CREADA", ENTIDAD, id.toString(), detalle);
        return obtener(id);
    }

    /** Anula una venta del POS pendiente de pago y sin pago en curso: lo apartado vuelve al disponible. */
    @Transactional
    public VentaResponse anular(Long id, Long usuarioId) {
        record Fila(String canal, String estado, Long ubicacion) {
        }
        Fila venta = jdbc.sql("""
                select v.canal, v.estado, d.ubicacion_id from venta v left join dispositivo_pos d on d.dispositivo_id = v.dispositivo_id
                 where v.venta_id = ? for update of v
                """).param(id)
                .query((rs, n) -> new Fila(rs.getString(1), rs.getString(2), (Long) rs.getObject(3))).optional()
                .orElseThrow(() -> ErrorNegocio.noEncontrado("una venta", id));
        if (!"POS".equals(venta.canal()) || !"PENDIENTE_PAGO".equals(venta.estado())) {
            throw ErrorNegocio.conflicto("venta-no-anulable", "La venta " + Ventas.codigo(id) + " está "
                    + nombreEstado(EstadoVenta.valueOf(venta.estado())) + ": solo se anula una venta del POS pendiente de pago.");
        }
        String pago = jdbc.sql("""
                select pago_id from intento_pago where venta_id = ? and estado in ('PENDIENTE', 'POR_VERIFICAR', 'APROBADO')
                 order by pago_id limit 1
                """).param(id).query(Long.class).optional().map(PagoService::codigo).orElse(null);
        if (pago != null) {
            throw ErrorNegocio.conflicto("pago-en-curso", "La venta " + Ventas.codigo(id) + " tiene el pago " + pago
                    + " en curso: resuélvelo o cancélalo antes de anularla.");
        }

        record Detalle(Long producto, Long unidad, int cantidad) {
        }
        List<Detalle> lineas = jdbc.sql("""
                update detalle_venta set vigente = false where venta_id = ? and vigente
                returning producto_id, unidad_id, cantidad
                """).param(id)
                .query((rs, n) -> new Detalle(rs.getLong(1), (Long) rs.getObject(2), rs.getInt(3))).list();
        for (Detalle linea : lineas) {
            stock.liberarReserva(linea.producto(), venta.ubicacion(), linea.cantidad());
            if (linea.unidad() != null) {
                stock.cambiarUnidades(List.of(linea.unidad()), "DISPONIBLE", venta.ubicacion());
            }
        }
        jdbc.sql("update venta set estado = 'ANULADA' where venta_id = ?").param(id).update();
        auditoria.registrar(usuarioId, "VENTA_ANULADA", ENTIDAD, id.toString(), Map.of("lineas", String.valueOf(lineas.size())));
        return obtener(id);
    }

    /** Ventas, de la más reciente a la más antigua; opcionalmente las de un POS. */
    @Transactional(readOnly = true)
    public PaginaResponse<VentaResponse> listar(Long dispositivoId, int pagina, int tamano) {
        int tamanoReal = Math.clamp(tamano, 1, InventarioService.TAMANO_MAXIMO_PAGINA);
        int paginaReal = Math.max(pagina, 0);
        String filtro = " where (cast(:pos as bigint) is null or dispositivo_id = :pos)";
        long total = jdbc.sql("select count(*) from venta" + filtro).param("pos", dispositivoId).query(Long.class).single();
        List<Long> ids = jdbc.sql("select venta_id from venta" + filtro + """
                 order by creado_en desc, venta_id desc limit :tamano offset :desde
                """).param("pos", dispositivoId).param("tamano", tamanoReal).param("desde", (long) paginaReal * tamanoReal)
                .query(Long.class).list();
        return new PaginaResponse<>(ids.stream().map(this::obtener).toList(), paginaReal, tamanoReal, total,
                (int) Math.ceilDiv(total, tamanoReal));
    }

    /** Comprobante interno de una venta. */
    @Transactional(readOnly = true)
    public VentaResponse obtener(Long id) {
        record Cabecera(Canal canal, EstadoVenta estado, java.time.Instant creadoEn, String vendedor, String dispositivo,
                String ubicacion, Long pedido, BigDecimal total) {
        }
        Cabecera c = jdbc.sql("""
                select v.canal, v.estado, v.creado_en, us.nombre, d.nombre, u.nombre, v.pedido_id, v.total
                  from venta v
                  join usuario us on us.usuario_id = v.usuario_id
                  left join dispositivo_pos d on d.dispositivo_id = v.dispositivo_id
                  left join ubicacion u on u.ubicacion_id = d.ubicacion_id
                 where v.venta_id = ?
                """).param(id)
                .query((rs, n) -> new Cabecera(Canal.valueOf(rs.getString(1)), EstadoVenta.valueOf(rs.getString(2)),
                        rs.getTimestamp(3).toInstant(), rs.getString(4), rs.getString(5), rs.getString(6),
                        (Long) rs.getObject(7), rs.getBigDecimal(8)))
                .optional()
                .orElseThrow(() -> ErrorNegocio.noEncontrado("una venta", id));
        List<LineaVentaResponse> lineas = jdbc.sql("""
                select p.producto_id, p.sku, p.nombre, p.serializado, p.activo, s.numero_serie, d.cantidad, d.precio_unitario
                  from detalle_venta d
                  join producto p on p.producto_id = d.producto_id
                  left join unidad_serializada s on s.unidad_id = d.unidad_id
                 where d.venta_id = ?
                 order by p.nombre, s.numero_serie, d.detalle_id
                """).param(id)
                .query((rs, n) -> {
                    int cantidad = rs.getInt(7);
                    BigDecimal precio = rs.getBigDecimal(8);
                    return new LineaVentaResponse(new ProductoResumen(rs.getLong(1), rs.getString(2), rs.getString(3),
                            rs.getBoolean(4), rs.getBoolean(5)), rs.getString(6), cantidad, precio,
                            precio.multiply(BigDecimal.valueOf(cantidad)));
                }).list();
        List<PagoDtos.PagoResponse> pagos = jdbc.sql(PagoService.SELECT
                        + " where venta_id = ? or (pedido_id is not null and pedido_id = ?) order by creado_en desc, pago_id desc")
                .params(id, c.pedido()).query((rs, n) -> PagoService.desde(rs)).list();
        return new VentaResponse(id, Ventas.codigo(id), c.canal(), c.estado(), c.creadoEn(), c.vendedor(), c.dispositivo(),
                c.ubicacion(), c.pedido() == null ? null : PedidoService.codigo(c.pedido()), c.total(), lineas, pagos);
    }

    // --- Apoyo ---------------------------------------------------------------------------------------

    private DispositivoResponse dispositivo(Long id) {
        record Fila(DispositivoResponse pos, boolean activo) {
        }
        Fila fila = jdbc.sql("""
                select d.dispositivo_id, d.nombre, u.ubicacion_id, u.nombre, u.tipo, d.activo
                  from dispositivo_pos d join ubicacion u on u.ubicacion_id = d.ubicacion_id
                 where d.dispositivo_id = ?
                """).param(id)
                .query((rs, n) -> new Fila(new DispositivoResponse(rs.getLong(1), rs.getString(2),
                        new UbicacionResponse(rs.getLong(3), rs.getString(4), rs.getString(5))), rs.getBoolean(6)))
                .optional()
                .orElseThrow(() -> ErrorNegocio.datoInvalido("dispositivo-inexistente", "No existe el punto de venta " + id + "."));
        if (!fila.activo()) {
            throw ErrorNegocio.datoInvalido("dispositivo-inactivo", "El punto de venta " + fila.pos().nombre() + " está desactivado.");
        }
        return fila.pos();
    }

    private void insertarDetalle(Long venta, Long producto, Long unidad, int cantidad, BigDecimal precio) {
        jdbc.sql("insert into detalle_venta (venta_id, producto_id, unidad_id, cantidad, precio_unitario) values (?, ?, ?, ?, ?)")
                .params(venta, producto, unidad, cantidad, precio).update();
    }

    private BigDecimal precio(Long productoId) {
        return jdbc.sql("select precio from producto where producto_id = ?").param(productoId).query(BigDecimal.class).single();
    }

    static String nombreEstado(EstadoVenta estado) {
        return switch (estado) {
            case PENDIENTE_PAGO -> "pendiente de pago";
            case CONFIRMADA -> "confirmada";
            case ANULADA -> "anulada";
        };
    }
}
