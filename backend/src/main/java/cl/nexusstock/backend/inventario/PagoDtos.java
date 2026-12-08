package cl.nexusstock.backend.inventario;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;

/**
 * Pagos simulados (HU-10; informe, sección 11). Uso académico: no se recibe ni se guarda ningún dato de
 * tarjeta; quien prueba elige qué responde el simulador.
 */
public final class PagoDtos {

    private PagoDtos() {
    }

    public enum EstadoPago {
        PENDIENTE, APROBADO, RECHAZADO, POR_VERIFICAR, CANCELADO
    }

    /** Lo que «responde el banco» en el simulador al crear el intento. */
    public enum RespuestaSimulada {
        /** El pago se aprueba de inmediato. */
        APROBAR,
        /** El pago se rechaza. */
        RECHAZAR,
        /** El banco todavía no responde: queda pendiente. */
        PENDIENTE,
        /** Se cortó la comunicación después de crear el intento: queda por verificar. */
        SIN_RESPUESTA
    }

    /** Resultado definitivo de un intento pendiente o por verificar. */
    public enum ResultadoFinal {
        APROBADO, RECHAZADO
    }

    /**
     * @param pedidoId        pedido web que se paga (o {@code ventaId} para una venta del POS)
     * @param idempotencyKey  la genera quien paga; si reintenta con la misma, recibe el mismo intento
     */
    public record PagoRequest(
            Long pedidoId,
            Long ventaId,
            @NotNull(message = "Falta la clave de idempotencia.") UUID idempotencyKey,
            @NotNull(message = "Elige la respuesta del simulador.") RespuestaSimulada respuesta) {
    }

    public record ResolucionRequest(@NotNull(message = "Indica el resultado.") ResultadoFinal resultado) {
    }

    public record PagoResponse(Long id, String codigo, EstadoPago estado, BigDecimal monto, Long pedidoId, Long ventaId,
            UUID idempotencyKey, Instant creadoEn) {
    }

    /** Intento de pago y si se creó en esta llamada (201) o ya existía con esa clave (200). */
    public record ResultadoPago(PagoResponse pago, boolean nuevo) {
    }
}
