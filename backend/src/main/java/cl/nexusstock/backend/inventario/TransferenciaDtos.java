package cl.nexusstock.backend.inventario;

import java.time.Instant;
import java.util.List;

import cl.nexusstock.backend.inventario.InventarioDtos.ProductoResumen;
import cl.nexusstock.backend.inventario.InventarioDtos.UbicacionResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** Datos que entran y salen de la API de transferencias (HU-04). */
public final class TransferenciaDtos {

    private TransferenciaDtos() {
    }

    /** Ciclo de vida: PREPARADA → ENVIADA → RECIBIDA, o PREPARADA → ANULADA. */
    public enum EstadoTransferencia {
        PREPARADA, ENVIADA, RECIBIDA, ANULADA
    }

    public record TransferenciaRequest(
            @NotNull(message = "Indica la ubicación de origen.")
            @Positive(message = "Indica la ubicación de origen.")
            Long origenId,
            @NotNull(message = "Indica la ubicación de destino.")
            @Positive(message = "Indica la ubicación de destino.")
            Long destinoId,
            @NotEmpty(message = "Agrega al menos un producto.")
            @Size(max = 50, message = "Una transferencia puede tener hasta 50 productos.")
            List<@Valid @NotNull(message = "Hay una línea vacía.") LineaRequest> lineas) {
    }

    /** Un producto de la transferencia: cantidad, o números de serie si el producto es serializado. */
    public record LineaRequest(
            @NotNull(message = "Indica el producto.")
            @Positive(message = "Indica el producto.")
            Long productoId,
            @Positive(message = "La cantidad debe ser mayor que cero.")
            @Max(value = 100_000, message = "La cantidad no puede superar 100.000.")
            Integer cantidad,
            @Size(max = 100, message = "Se pueden indicar hasta 100 números de serie por producto.")
            List<@NotBlank(message = "Hay un número de serie vacío.") String> numerosSerie) {
    }

    public record LineaResponse(ProductoResumen producto, int cantidad, List<String> numerosSerie) {
    }

    public record TransferenciaResponse(Long id, String codigo, EstadoTransferencia estado, UbicacionResponse origen,
            UbicacionResponse destino, String creadaPor, Instant creadaEn, Instant recibidaEn, int unidades,
            List<LineaResponse> lineas) {
    }
}
