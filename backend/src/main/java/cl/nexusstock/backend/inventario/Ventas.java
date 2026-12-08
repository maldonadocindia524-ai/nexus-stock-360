package cl.nexusstock.backend.inventario;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import cl.nexusstock.backend.auditoria.AuditoriaService;
import cl.nexusstock.backend.comun.ErrorNegocio;

/**
 * Confirmación de ventas: lo único que descuenta stock por una compra. Se llama desde {@link PagoService}
 * dentro de la transacción del pago aprobado (informe 7.3 y 7.4: «si el pago se aprueba, el pedido se
 * confirma y se registra el movimiento correspondiente»).
 */
@Component
class Ventas {

    private final JdbcClient jdbc;
    private final OperacionesStock stock;
    private final AuditoriaService auditoria;

    Ventas(JdbcClient jdbc, OperacionesStock stock, AuditoriaService auditoria) {
        this.jdbc = jdbc;
        this.stock = stock;
        this.auditoria = auditoria;
    }

    /**
     * Pedido web pagado: pasa a PAGADO, sus reservas a CONFIRMADA, se crea la venta WEB con su detalle y el
     * stock reservado sale de verdad (movimiento VENTA). Todo condicional: un pedido se confirma una vez.
     *
     * @return id de la venta creada
     */
    Long confirmarPedido(Long pedidoId, Long usuarioId) {
        int actualizados = jdbc.sql("update pedido set estado = 'PAGADO' where pedido_id = ? and estado = 'PENDIENTE_PAGO'")
                .param(pedidoId).update();
        if (actualizados == 0) {
            throw ErrorNegocio.conflicto("pedido-no-pagable",
                    "El pedido " + PedidoService.codigo(pedidoId) + " ya no está pendiente de pago.");
        }
        record Fila(Long producto, Long ubicacion, Long unidad, int cantidad, BigDecimal precio) {
        }
        List<Fila> reservas = jdbc.sql("""
                update reserva_stock r set estado = 'CONFIRMADA'
                  from detalle_pedido d
                 where r.pedido_id = ? and r.estado = 'ACTIVA'
                   and d.pedido_id = r.pedido_id and d.producto_id = r.producto_id
                returning r.producto_id, r.ubicacion_id, r.unidad_id, r.cantidad, d.precio_unitario
                """).param(pedidoId)
                .query((rs, n) -> new Fila(rs.getLong(1), rs.getLong(2), (Long) rs.getObject(3), rs.getInt(4), rs.getBigDecimal(5)))
                .list();
        if (reservas.isEmpty()) {
            throw new IllegalStateException("El pedido " + pedidoId + " no tiene reservas activas que confirmar.");
        }
        record Pedido(Long cliente, BigDecimal total) {
        }
        Pedido pedido = jdbc.sql("select usuario_id, total from pedido where pedido_id = ?").param(pedidoId)
                .query((rs, n) -> new Pedido(rs.getLong(1), rs.getBigDecimal(2))).single();
        Long ventaId = jdbc.sql("""
                insert into venta (pedido_id, usuario_id, canal, estado, total) values (?, ?, 'WEB', 'CONFIRMADA', ?)
                returning venta_id
                """).params(pedidoId, pedido.cliente(), pedido.total()).query(Long.class).single();
        String codigo = codigo(ventaId);
        for (Fila r : reservas) {
            jdbc.sql("insert into detalle_venta (venta_id, producto_id, unidad_id, cantidad, precio_unitario) values (?, ?, ?, ?, ?)")
                    .params(ventaId, r.producto(), r.unidad(), r.cantidad(), r.precio()).update();
            stock.consumirReserva(r.producto(), r.ubicacion(), r.cantidad());
            if (r.unidad() != null) {
                stock.cambiarUnidades(List.of(r.unidad()), "VENDIDA", r.ubicacion());
            }
            stock.movimiento(r.producto(), r.ubicacion(), r.unidad(), "VENTA", r.cantidad(), null, codigo, usuarioId);
        }
        auditoria.registrar(usuarioId, "VENTA_CONFIRMADA", "venta", ventaId.toString(), Map.of(
                "canal", "WEB", "pedido", PedidoService.codigo(pedidoId), "total", pedido.total().toPlainString()));
        return ventaId;
    }

    /**
     * Bloquea (FOR UPDATE) una venta del POS para cobrarla (HU-09). Solo el personal cobra ventas
     * presenciales; para un cliente no existe. Una venta web se paga a través de su pedido.
     */
    PagoService.Cobro bloquearVentaParaCobro(Long ventaId, boolean esPersonal) {
        record Fila(String canal, String estado, BigDecimal total) {
        }
        Fila fila = jdbc.sql("select canal, estado, total from venta where venta_id = ? for update").param(ventaId)
                .query((rs, n) -> new Fila(rs.getString(1), rs.getString(2), rs.getBigDecimal(3))).optional()
                .filter(f -> esPersonal)
                .orElseThrow(() -> ErrorNegocio.noEncontrado("una venta", ventaId));
        if (!"POS".equals(fila.canal())) {
            throw ErrorNegocio.conflicto("venta-no-pagable", "La venta " + codigo(ventaId)
                    + " es de la tienda web: se paga a través de su pedido.");
        }
        return new CobroVenta(ventaId, fila.total(), fila.estado());
    }

    private record CobroVenta(Long ventaId, BigDecimal monto, String estado) implements PagoService.Cobro {
        @Override
        public Long pedidoId() {
            return null;
        }

        @Override
        public String descripcion() {
            return codigo(ventaId);
        }

        @Override
        public void validarPagable() {
            if (!"PENDIENTE_PAGO".equals(estado)) {
                throw ErrorNegocio.conflicto("venta-no-pagable", "La venta " + descripcion() + " está "
                        + VentaService.nombreEstado(VentaDtos.EstadoVenta.valueOf(estado)) + ": solo se cobra una venta pendiente de pago.");
            }
        }
    }

    /**
     * Venta del POS pagada (HU-09): pasa a CONFIRMADA y el stock apartado sale de verdad de la ubicación
     * del POS (movimiento VENTA); las unidades serializadas quedan vendidas. Condicional: se confirma una vez.
     *
     * @return id de la venta
     */
    Long confirmarVentaPos(Long ventaId, Long usuarioId) {
        int actualizados = jdbc.sql("update venta set estado = 'CONFIRMADA' where venta_id = ? and estado = 'PENDIENTE_PAGO'")
                .param(ventaId).update();
        if (actualizados == 0) {
            throw ErrorNegocio.conflicto("venta-no-pagable", "La venta " + codigo(ventaId) + " ya no está pendiente de pago.");
        }
        record Linea(Long producto, Long ubicacion, Long unidad, int cantidad) {
        }
        List<Linea> lineas = jdbc.sql("""
                select d.producto_id, p.ubicacion_id, d.unidad_id, d.cantidad
                  from detalle_venta d
                  join venta v on v.venta_id = d.venta_id
                  join dispositivo_pos p on p.dispositivo_id = v.dispositivo_id
                 where d.venta_id = ? and d.vigente
                 order by d.producto_id, d.detalle_id
                """).param(ventaId)
                .query((rs, n) -> new Linea(rs.getLong(1), rs.getLong(2), (Long) rs.getObject(3), rs.getInt(4))).list();
        String codigo = codigo(ventaId);
        for (Linea l : lineas) {
            stock.consumirReserva(l.producto(), l.ubicacion(), l.cantidad());
            if (l.unidad() != null) {
                stock.cambiarUnidades(List.of(l.unidad()), "VENDIDA", l.ubicacion());
            }
            stock.movimiento(l.producto(), l.ubicacion(), l.unidad(), "VENTA", l.cantidad(), null, codigo, usuarioId);
        }
        BigDecimal total = jdbc.sql("select total from venta where venta_id = ?").param(ventaId).query(BigDecimal.class).single();
        auditoria.registrar(usuarioId, "VENTA_CONFIRMADA", "venta", ventaId.toString(), Map.of(
                "canal", "POS", "total", total.toPlainString()));
        return ventaId;
    }

    /** Número del comprobante interno: VTA-000012. */
    static String codigo(Long id) {
        return "VTA-%06d".formatted(id);
    }
}
