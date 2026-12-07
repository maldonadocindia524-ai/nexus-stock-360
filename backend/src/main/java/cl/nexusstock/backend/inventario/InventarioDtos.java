package cl.nexusstock.backend.inventario;

import java.time.Instant;
import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** Datos que entran y salen de la API de inventario (HU-03). */
public final class InventarioDtos {

    private InventarioDtos() {
    }

    /** Movimientos que una persona registra a mano. Las ventas y transferencias los generan otros procesos. */
    public enum TipoMovimientoManual {
        /** Recepción de mercadería: suma stock. */
        ENTRADA,
        /** Salida con motivo (devolución a proveedor, merma, uso interno): resta stock. */
        SALIDA,
        /** Corrección por conteo: suma stock. Solo supervisión o administración. */
        AJUSTE_POSITIVO,
        /** Corrección por conteo: resta stock. Solo supervisión o administración. */
        AJUSTE_NEGATIVO;

        boolean sumaStock() {
            return this == ENTRADA || this == AJUSTE_POSITIVO;
        }

        boolean esAjuste() {
            return this == AJUSTE_POSITIVO || this == AJUSTE_NEGATIVO;
        }
    }

    public record UbicacionResponse(Long id, String nombre, String tipo) {
    }

    public record ProductoResumen(Long id, String sku, String nombre, boolean serializado, boolean activo) {
    }

    /**
     * Saldo de un producto en una ubicación.
     *
     * @param fisica          unidades presentes en la ubicación
     * @param reservada       comprometidas en pedidos web
     * @param asignadaOffline apartadas en cupos offline abiertos de los POS de la ubicación
     * @param disponible      lo que se puede vender o sacar: física − reservada − asignada offline
     * @param enTransito      enviada hacia esta ubicación por transferencias aún no recibidas (HU-04)
     */
    public record SaldoResponse(Long id, ProductoResumen producto, UbicacionResponse ubicacion, int fisica,
            int reservada, int asignadaOffline, int disponible, int enTransito) {
    }

    public record UnidadResponse(Long id, String numeroSerie, String estado) {
    }

    public record MovimientoResponse(Long id, Instant fecha, String tipo, Long productoId, String sku,
            String producto, Long ubicacionId, String ubicacion, String numeroSerie, int cantidad, String motivo,
            String referencia, String usuario) {
    }

    /** Resultado de registrar un movimiento: los registros creados y el saldo que quedó. */
    public record RegistroResponse(List<Long> movimientos, SaldoResponse saldo) {
    }

    /**
     * Movimiento manual. Productos sin número de serie usan {@code cantidad}; productos serializados,
     * {@code numerosSerie} (una unidad por número).
     */
    public record MovimientoRequest(
            @NotNull(message = "Indica el tipo de movimiento.")
            TipoMovimientoManual tipo,
            @NotNull(message = "Indica el producto.")
            @Positive(message = "Indica el producto.")
            Long productoId,
            @NotNull(message = "Indica la ubicación.")
            @Positive(message = "Indica la ubicación.")
            Long ubicacionId,
            @Positive(message = "La cantidad debe ser mayor que cero.")
            @Max(value = 100_000, message = "La cantidad no puede superar 100.000 por movimiento.")
            Integer cantidad,
            @Size(max = 100, message = "Se pueden registrar hasta 100 números de serie por movimiento.")
            List<@NotBlank(message = "Hay un número de serie vacío.")
                 @Size(max = 60, message = "Cada número de serie puede tener hasta 60 caracteres.") String> numerosSerie,
            @Size(max = 300, message = "El motivo puede tener hasta 300 caracteres.")
            String motivo,
            @Size(max = 120, message = "La referencia puede tener hasta 120 caracteres.")
            String referencia) {
    }
}
