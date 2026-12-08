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

    /** Venta del POS (HU-09). */
    PagoService.Cobro bloquearVentaParaCobro(Long ventaId, boolean esPersonal) {
        throw ErrorNegocio.datoInvalido("venta-pos-no-disponible", "Las ventas del POS llegan con HU-09.");
    }

    /** Venta del POS (HU-09). */
    Long confirmarVentaPos(Long ventaId, Long usuarioId) {
        throw ErrorNegocio.datoInvalido("venta-pos-no-disponible", "Las ventas del POS llegan con HU-09.");
    }

    /** Número del comprobante interno: VTA-000012. */
    static String codigo(Long id) {
        return "VTA-%06d".formatted(id);
    }
}
