package cl.nexusstock.backend.inventario;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import cl.nexusstock.backend.inventario.InventarioDtos.ProductoResumen;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** Pedidos web con reserva de stock (HU-05). */
public final class PedidoDtos {

    private PedidoDtos() {
    }

    public enum EstadoPedido {
        PENDIENTE_PAGO, PAGADO, CANCELADO, EXPIRADO
    }

    public enum EstadoReserva {
        ACTIVA, CONFIRMADA, LIBERADA, VENCIDA
    }

    /** Lo que el cliente quiere comprar. El precio lo pone el servidor, nunca el navegador. */
    public record PedidoRequest(
            @NotEmpty(message = "Agrega al menos un producto.")
            @Size(max = 20, message = "Un pedido admite hasta 20 productos distintos.")
            List<@Valid @NotNull LineaPedidoRequest> lineas) {
    }

    public record LineaPedidoRequest(
            @NotNull(message = "Indica el producto.") Long productoId,
            @NotNull(message = "Indica la cantidad.")
            @Positive(message = "La cantidad debe ser mayor que cero.")
            @Max(value = 99, message = "Puedes comprar hasta 99 unidades de un producto.")
            Integer cantidad) {
    }

    /**
     * Una línea del pedido.
     *
     * @param reservas de dónde se apartó el stock y en qué estado está esa reserva
     */
    public record LineaPedidoResponse(ProductoResumen producto, int cantidad, BigDecimal precioUnitario,
            BigDecimal subtotal, List<ReservaResponse> reservas) {
    }

    /** @param numeroSerie unidad apartada, en productos con número de serie */
    public record ReservaResponse(Long id, String ubicacion, int cantidad, String numeroSerie, EstadoReserva estado) {
    }

    /**
     * @param venceEn hasta cuándo se mantiene la reserva si el pedido no se paga
     * @param pagos   intentos de pago simulados (HU-10), del más reciente al más antiguo
     */
    public record PedidoResponse(Long id, String codigo, EstadoPedido estado, String cliente, BigDecimal total,
            Instant creadoEn, Instant venceEn, List<LineaPedidoResponse> lineas, List<PagoDtos.PagoResponse> pagos) {
    }
}
