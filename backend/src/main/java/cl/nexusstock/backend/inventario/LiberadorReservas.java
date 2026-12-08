package cl.nexusstock.backend.inventario;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Tarea automática que libera las reservas vencidas (HU-05; informe 10.4). Se puede apagar con
 * {@code nexus.reservas.liberacion-automatica=false}; la frecuencia se ajusta con {@code nexus.reservas.revision}.
 */
@Component
@ConditionalOnProperty(name = "nexus.reservas.liberacion-automatica", havingValue = "true", matchIfMissing = true)
class LiberadorReservas {

    private static final Logger LOG = LoggerFactory.getLogger(LiberadorReservas.class);

    private final PedidoService pedidos;

    LiberadorReservas(PedidoService pedidos) {
        this.pedidos = pedidos;
    }

    @Scheduled(initialDelayString = "${nexus.reservas.revision:30s}", fixedDelayString = "${nexus.reservas.revision:30s}")
    void liberarVencidas() {
        int expirados = pedidos.liberarVencidas();
        if (expirados > 0) {
            LOG.info("Reservas vencidas liberadas: {} pedido(s) expirado(s).", expirados);
        }
    }
}
