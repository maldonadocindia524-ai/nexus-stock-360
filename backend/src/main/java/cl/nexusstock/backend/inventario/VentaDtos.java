package cl.nexusstock.backend.inventario;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import cl.nexusstock.backend.inventario.InventarioDtos.ProductoResumen;
import cl.nexusstock.backend.inventario.InventarioDtos.UbicacionResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** Ventas presenciales en el POS y comprobante interno (HU-09). */
public final class VentaDtos {

    private VentaDtos() {
    }

    public enum Canal {
        WEB, POS, POS_OFFLINE
    }

    public enum EstadoVenta {
        PENDIENTE_PAGO, CONFIRMADA, ANULADA
    }

    /** Punto de venta autorizado y la ubicación de la que descuenta stock. */
    public record DispositivoResponse(Long id, String nombre, UbicacionResponse ubicacion) {
    }

    /** Lo que el vendedor registra en el mesón. El precio lo pone el servidor. */
    public record VentaRequest(
            @NotNull(message = "Indica el punto de venta.") Long dispositivoId,
            @NotEmpty(message = "Agrega al menos un producto.")
            @Size(max = 30, message = "Una venta admite hasta 30 productos distintos.")
            List<@Valid @NotNull LineaVentaRequest> lineas) {
    }

    /**
     * Un producto de la venta: la cantidad, o los números de serie de las unidades que se entregan si el
     * producto se controla por número de serie.
     */
    public record LineaVentaRequest(
            @NotNull(message = "Indica el producto.") Long productoId,
            @Positive(message = "La cantidad debe ser mayor que cero.")
            @Max(value = 99, message = "Puedes vender hasta 99 unidades de un producto.")
            Integer cantidad,
            @Size(max = 99, message = "Hasta 99 números de serie por producto.") List<@NotNull String> numerosSerie) {
    }

    public record LineaVentaResponse(ProductoResumen producto, String numeroSerie, int cantidad,
            BigDecimal precioUnitario, BigDecimal subtotal) {
    }

    /** Comprobante interno de la venta (no es un documento tributario). */
    public record VentaResponse(
            Long id,
            String codigo,
            Canal canal,
            EstadoVenta estado,
            Instant creadoEn,
            String vendedor,
            String dispositivo,
            String ubicacion,
            String pedido,
            BigDecimal total,
            List<LineaVentaResponse> lineas,
            List<PagoDtos.PagoResponse> pagos) {
    }
}
