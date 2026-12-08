package cl.nexusstock.backend.inventario;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import cl.nexusstock.backend.auditoria.AuditoriaService;
import cl.nexusstock.backend.catalogo.CatalogoDtos.PaginaResponse;
import cl.nexusstock.backend.comun.ErrorNegocio;
import cl.nexusstock.backend.inventario.InventarioDtos.ProductoResumen;
import cl.nexusstock.backend.inventario.InventarioDtos.UbicacionResponse;
import cl.nexusstock.backend.inventario.PedidoDtos.EstadoPedido;
import cl.nexusstock.backend.inventario.PedidoDtos.EstadoReserva;
import cl.nexusstock.backend.inventario.PedidoDtos.LineaPedidoRequest;
import cl.nexusstock.backend.inventario.PedidoDtos.LineaPedidoResponse;
import cl.nexusstock.backend.inventario.PedidoDtos.PedidoRequest;
import cl.nexusstock.backend.inventario.PedidoDtos.PedidoResponse;
import cl.nexusstock.backend.inventario.PedidoDtos.ReservaResponse;

/**
 * Pedidos web que reservan stock (HU-05, RF-08; informe, secciones 7.3, 10.3 y 10.4).
 *
 * <ul>
 *   <li>Al crear el pedido, cada producto se reserva en una sola ubicación (bodega primero, después
 *       tienda) con una actualización condicional: si dos clientes van por la última unidad, solo uno la
 *       obtiene. Si algún producto no alcanza, no se reserva nada.</li>
 *   <li>La reserva vence (por defecto en 15 minutos). Una tarea automática libera las vencidas, salvo que
 *       el pedido tenga un pago aprobado, pendiente o por verificar (eso lo resuelve HU-10).</li>
 *   <li>El cliente puede cancelar su pedido mientras esté pendiente de pago: el stock vuelve al disponible.</li>
 * </ul>
 * Reservar no mueve stock físico: no deja movimientos de inventario, sí auditoría. La venta (que sí
 * descuenta stock) ocurre al confirmar el pago, en HU-10.
 */
@Service
public class PedidoService {

    private static final String ENTIDAD = "pedido";

    /** Estados de pago que impiden liberar una reserva vencida: el pago está aprobado o en curso. */
    private static final String SIN_PAGO_EN_CURSO = """
            not exists (select 1 from intento_pago g
                         where g.pedido_id = p.pedido_id and g.estado in ('APROBADO', 'PENDIENTE', 'POR_VERIFICAR'))""";

    private final JdbcClient jdbc;
    private final OperacionesStock stock;
    private final AuditoriaService auditoria;
    private final TransactionTemplate transaccion;
    private final Duration duracionReserva;

    public PedidoService(JdbcClient jdbc, OperacionesStock stock, AuditoriaService auditoria,
            TransactionTemplate transaccion, @Value("${nexus.reservas.duracion:15m}") Duration duracionReserva) {
        this.jdbc = jdbc;
        this.stock = stock;
        this.auditoria = auditoria;
        this.transaccion = transaccion;
        this.duracionReserva = duracionReserva;
    }

    /** Crea el pedido y reserva todo su stock, o no crea nada. */
    @Transactional
    public PedidoResponse crear(PedidoRequest datos, Long clienteId) {
        record Linea(ProductoResumen producto, int cantidad, BigDecimal precio) {
        }
        List<Linea> lineas = new ArrayList<>();
        Set<Long> productos = new HashSet<>();
        for (LineaPedidoRequest linea : datos.lineas()) {
            ProductoResumen producto = stock.producto(linea.productoId());
            if (!productos.add(producto.id())) {
                throw ErrorNegocio.datoInvalido("producto-repetido",
                        "El producto " + producto.nombre() + " está dos veces: indícalo en una sola línea.");
            }
            if (!producto.activo()) {
                throw ErrorNegocio.datoInvalido("producto-inactivo", producto.nombre() + " ya no está a la venta.");
            }
            lineas.add(new Linea(producto, linea.cantidad(), precio(producto.id())));
        }
        // Siempre en el mismo orden: dos pedidos con los mismos productos bloquean las filas en igual secuencia.
        lineas.sort(Comparator.comparing(l -> l.producto().id()));

        BigDecimal total = lineas.stream().map(l -> l.precio().multiply(BigDecimal.valueOf(l.cantidad())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        Long id = jdbc.sql("insert into pedido (usuario_id, total) values (?, ?) returning pedido_id")
                .params(clienteId, total).query(Long.class).single();

        List<UbicacionResponse> ubicaciones = stock.ubicacionesParaVentaWeb();
        Map<String, String> detalle = new LinkedHashMap<>();
        for (Linea linea : lineas) {
            jdbc.sql("insert into detalle_pedido (pedido_id, producto_id, cantidad, precio_unitario) values (?, ?, ?, ?)")
                    .params(id, linea.producto().id(), linea.cantidad(), linea.precio()).update();
            UbicacionResponse desde = reservar(id, linea.producto(), linea.cantidad(), ubicaciones);
            detalle.put(linea.producto().sku(), linea.cantidad() + " en " + desde.nombre());
        }
        auditoria.registrar(clienteId, "PEDIDO_CREADO", ENTIDAD, id.toString(), detalle);
        return obtener(id);
    }

    /** Pedidos de un cliente, del más reciente al más antiguo. */
    @Transactional(readOnly = true)
    public PaginaResponse<PedidoResponse> listarDe(Long clienteId, int pagina, int tamano) {
        int tamanoReal = Math.clamp(tamano, 1, InventarioService.TAMANO_MAXIMO_PAGINA);
        int paginaReal = Math.max(pagina, 0);
        long total = jdbc.sql("select count(*) from pedido where usuario_id = ?").param(clienteId).query(Long.class).single();
        List<Long> ids = jdbc.sql("""
                select pedido_id from pedido where usuario_id = ?
                 order by creado_en desc, pedido_id desc limit ? offset ?
                """).params(clienteId, tamanoReal, (long) paginaReal * tamanoReal).query(Long.class).list();
        return new PaginaResponse<>(ids.stream().map(this::obtener).toList(), paginaReal, tamanoReal, total,
                (int) Math.ceilDiv(total, tamanoReal));
    }

    /**
     * Un pedido. El cliente solo ve los suyos: para cualquier otro responde 404, sin revelar que existe.
     */
    @Transactional(readOnly = true)
    public PedidoResponse obtenerPara(Long id, Long usuarioId, boolean esPersonal) {
        if (!esPersonal && !duenoDe(id).equals(usuarioId)) {
            throw ErrorNegocio.noEncontrado("un pedido", id);
        }
        return obtener(id);
    }

    /** El cliente desiste: el pedido queda cancelado y el stock vuelve al disponible. */
    @Transactional
    public PedidoResponse cancelar(Long id, Long clienteId) {
        if (!duenoDe(id).equals(clienteId)) {
            throw ErrorNegocio.noEncontrado("un pedido", id);
        }
        int actualizados = jdbc.sql("""
                update pedido set estado = 'CANCELADO' where pedido_id = ? and estado = 'PENDIENTE_PAGO'
                """).param(id).update();
        if (actualizados == 0) {
            throw ErrorNegocio.conflicto("estado-pedido", "El pedido " + codigo(id) + " está "
                    + nombreEstado(obtener(id).estado()) + ": solo se puede cancelar un pedido pendiente de pago.");
        }
        int unidades = liberar(id, EstadoReserva.LIBERADA);
        auditoria.registrar(clienteId, "PEDIDO_CANCELADO", ENTIDAD, id.toString(),
                Map.of("unidadesLiberadas", Integer.toString(unidades)));
        return obtener(id);
    }

    /**
     * Libera las reservas vencidas (informe 10.4). Cada pedido se procesa en su propia transacción y con
     * cambios condicionales, así la tarea es idempotente: si corre dos veces a la vez, cada pedido expira
     * una sola vez.
     *
     * @return pedidos que expiraron en esta pasada
     */
    public int liberarVencidas() {
        List<Long> vencidos = jdbc.sql("""
                select distinct p.pedido_id from pedido p
                  join reserva_stock r on r.pedido_id = p.pedido_id
                 where p.estado = 'PENDIENTE_PAGO' and r.estado = 'ACTIVA' and r.vence_en <= now()
                   and %s
                 order by p.pedido_id
                """.formatted(SIN_PAGO_EN_CURSO)).query(Long.class).list();
        int expirados = 0;
        for (Long id : vencidos) {
            Boolean expiro = transaccion.execute(estado -> {
                int actualizados = jdbc.sql("""
                        update pedido p set estado = 'EXPIRADO'
                         where p.pedido_id = ? and p.estado = 'PENDIENTE_PAGO' and %s
                        """.formatted(SIN_PAGO_EN_CURSO)).param(id).update();
                if (actualizados == 0) {
                    return false;
                }
                int unidades = liberar(id, EstadoReserva.VENCIDA);
                auditoria.registrar(null, "PEDIDO_EXPIRADO", ENTIDAD, id.toString(),
                        Map.of("unidadesLiberadas", Integer.toString(unidades)));
                return true;
            });
            if (Boolean.TRUE.equals(expiro)) {
                expirados++;
            }
        }
        return expirados;
    }

    // --- Apoyo ---------------------------------------------------------------------------------------

    /**
     * Reserva la línea completa en la primera ubicación donde alcance. En productos serializados toma
     * unidades concretas (saltando las que otra compra está tomando en ese momento).
     */
    private UbicacionResponse reservar(Long pedidoId, ProductoResumen producto, int cantidad,
            List<UbicacionResponse> ubicaciones) {
        for (UbicacionResponse ubicacion : ubicaciones) {
            if (producto.serializado()) {
                List<Long> unidades = stock.bloquearUnidadesLibres(producto.id(), ubicacion.id(), cantidad);
                if (unidades.size() == cantidad && stock.reservar(producto.id(), ubicacion.id(), cantidad)) {
                    stock.cambiarUnidades(unidades, "RESERVADA", ubicacion.id());
                    unidades.forEach(unidad -> insertarReserva(pedidoId, producto.id(), ubicacion.id(), unidad, 1));
                    return ubicacion;
                }
            } else if (stock.reservar(producto.id(), ubicacion.id(), cantidad)) {
                insertarReserva(pedidoId, producto.id(), ubicacion.id(), null, cantidad);
                return ubicacion;
            }
        }
        int maximo = ubicaciones.stream().mapToInt(u -> stock.disponible(producto.id(), u.id())).max().orElse(0);
        throw ErrorNegocio.conflicto("stock-insuficiente", maximo == 0
                ? producto.nombre() + " está agotado."
                : "No hay stock suficiente de " + producto.nombre() + ": puedes comprar hasta " + maximo
                        + " y pediste " + cantidad + ".");
    }

    private void insertarReserva(Long pedidoId, Long productoId, Long ubicacionId, Long unidadId, int cantidad) {
        jdbc.sql("""
                insert into reserva_stock (pedido_id, producto_id, ubicacion_id, unidad_id, cantidad, vence_en)
                values (?, ?, ?, ?, ?, now() + make_interval(secs => ?))
                """).params(pedidoId, productoId, ubicacionId, unidadId, cantidad, duracionReserva.toSeconds()).update();
    }

    /**
     * Cierra las reservas activas del pedido y devuelve su stock al disponible. Solo toca las que siguen
     * activas: llamarlo dos veces no libera dos veces.
     *
     * @return unidades liberadas
     */
    private int liberar(Long pedidoId, EstadoReserva nuevoEstado) {
        record Liberada(Long producto, Long ubicacion, Long unidad, int cantidad) {
        }
        List<Liberada> liberadas = jdbc.sql("""
                update reserva_stock set estado = ? where pedido_id = ? and estado = 'ACTIVA'
                returning producto_id, ubicacion_id, unidad_id, cantidad
                """).params(nuevoEstado.name(), pedidoId)
                .query((rs, n) -> new Liberada(rs.getLong(1), rs.getLong(2), (Long) rs.getObject(3), rs.getInt(4))).list();
        int unidades = 0;
        for (Liberada r : liberadas) {
            stock.liberarReserva(r.producto(), r.ubicacion(), r.cantidad());
            if (r.unidad() != null) {
                stock.cambiarUnidades(List.of(r.unidad()), "DISPONIBLE", r.ubicacion());
            }
            unidades += r.cantidad();
        }
        return unidades;
    }

    private PedidoResponse obtener(Long id) {
        record Cabecera(EstadoPedido estado, String cliente, BigDecimal total, java.time.Instant creadoEn) {
        }
        Cabecera c = jdbc.sql("""
                select p.estado, u.nombre, p.total, p.creado_en from pedido p
                  join usuario u on u.usuario_id = p.usuario_id where p.pedido_id = ?
                """).param(id)
                .query((rs, n) -> new Cabecera(EstadoPedido.valueOf(rs.getString(1)), rs.getString(2), rs.getBigDecimal(3),
                        rs.getTimestamp(4).toInstant()))
                .optional().orElseThrow(() -> ErrorNegocio.noEncontrado("un pedido", id));

        record Reserva(Long productoId, ReservaResponse datos, java.time.Instant venceEn) {
        }
        List<Reserva> reservas = jdbc.sql("""
                select r.producto_id, r.reserva_id, ub.nombre, r.cantidad, s.numero_serie, r.estado, r.vence_en
                  from reserva_stock r
                  join ubicacion ub on ub.ubicacion_id = r.ubicacion_id
                  left join unidad_serializada s on s.unidad_id = r.unidad_id
                 where r.pedido_id = ? order by r.reserva_id
                """).param(id)
                .query((rs, n) -> new Reserva(rs.getLong(1), new ReservaResponse(rs.getLong(2), rs.getString(3), rs.getInt(4),
                        rs.getString(5), EstadoReserva.valueOf(rs.getString(6))), rs.getTimestamp(7).toInstant()))
                .list();

        List<LineaPedidoResponse> lineas = jdbc.sql("""
                select p.producto_id, p.sku, p.nombre, p.serializado, p.activo, d.cantidad, d.precio_unitario
                  from detalle_pedido d join producto p on p.producto_id = d.producto_id
                 where d.pedido_id = ? order by d.detalle_pedido_id
                """).param(id)
                .query((rs, n) -> {
                    long productoId = rs.getLong(1);
                    return linea(rs, reservas.stream().filter(r -> r.productoId() == productoId).map(Reserva::datos).toList());
                })
                .list();
        java.time.Instant venceEn = reservas.stream().map(Reserva::venceEn).max(Comparator.naturalOrder()).orElse(null);
        List<PagoDtos.PagoResponse> pagos = jdbc.sql(PagoService.SELECT + " where pedido_id = ? order by creado_en desc, pago_id desc")
                .param(id).query((rs, n) -> PagoService.desde(rs)).list();
        return new PedidoResponse(id, codigo(id), c.estado(), c.cliente(), c.total(), c.creadoEn(), venceEn, lineas, pagos);
    }

    private static LineaPedidoResponse linea(ResultSet rs, List<ReservaResponse> reservas) throws SQLException {
        BigDecimal precio = rs.getBigDecimal(7);
        int cantidad = rs.getInt(6);
        return new LineaPedidoResponse(new ProductoResumen(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getBoolean(4), rs.getBoolean(5)), cantidad, precio, precio.multiply(BigDecimal.valueOf(cantidad)), reservas);
    }

    private Long duenoDe(Long id) {
        return jdbc.sql("select usuario_id from pedido where pedido_id = ?").param(id).query(Long.class).optional()
                .orElseThrow(() -> ErrorNegocio.noEncontrado("un pedido", id));
    }

    private BigDecimal precio(Long productoId) {
        return jdbc.sql("select precio from producto where producto_id = ?").param(productoId).query(BigDecimal.class).single();
    }

    private static String nombreEstado(EstadoPedido estado) {
        return switch (estado) {
            case PENDIENTE_PAGO -> "pendiente de pago";
            case PAGADO -> "pagado";
            case CANCELADO -> "cancelado";
            case EXPIRADO -> "expirado";
        };
    }

    /** Código legible del pedido: PED-000012. */
    static String codigo(Long id) {
        return "PED-%06d".formatted(id);
    }
}
