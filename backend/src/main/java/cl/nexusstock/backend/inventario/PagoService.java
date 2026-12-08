package cl.nexusstock.backend.inventario;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cl.nexusstock.backend.auditoria.AuditoriaService;
import cl.nexusstock.backend.comun.ErrorNegocio;
import cl.nexusstock.backend.inventario.PagoDtos.EstadoPago;
import cl.nexusstock.backend.inventario.PagoDtos.PagoRequest;
import cl.nexusstock.backend.inventario.PagoDtos.PagoResponse;
import cl.nexusstock.backend.inventario.PagoDtos.ResultadoFinal;
import cl.nexusstock.backend.inventario.PagoDtos.ResultadoPago;

/**
 * Simulador de pagos (HU-10, RF-13 y RF-14; informe, sección 11). Uso académico: no procesa dinero ni
 * recibe datos de tarjeta.
 *
 * <ul>
 *   <li>Cada intento tiene una clave de idempotencia: repetir la llamada con la misma clave devuelve el
 *       mismo intento, nunca crea un segundo cobro.</li>
 *   <li>Un pedido tiene a lo más un pago en curso o aprobado. El pedido se bloquea (FOR UPDATE) mientras
 *       se crea o se resuelve un pago, así dos pagos simultáneos no pueden aprobarse ambos.</li>
 *   <li>Al aprobarse, la compra se confirma en la misma transacción ({@link Ventas#confirmarPedido}).</li>
 * </ul>
 */
@Service
public class PagoService {

    private static final String ENTIDAD = "intento_pago";

    private final JdbcClient jdbc;
    private final Ventas ventas;
    private final AuditoriaService auditoria;

    public PagoService(JdbcClient jdbc, Ventas ventas, AuditoriaService auditoria) {
        this.jdbc = jdbc;
        this.ventas = ventas;
        this.auditoria = auditoria;
    }

    /**
     * Crea un intento de pago y aplica la respuesta simulada.
     *
     * @param usuarioId  quien paga
     * @param esPersonal si es del personal (paga ventas del POS) o un cliente (paga sus pedidos)
     */
    @Transactional
    public ResultadoPago crear(PagoRequest datos, Long usuarioId, boolean esPersonal) {
        if ((datos.pedidoId() == null) == (datos.ventaId() == null)) {
            throw ErrorNegocio.datoInvalido("destino-pago", "Indica qué se paga: un pedido o una venta.");
        }
        Cobro cobro = datos.pedidoId() != null
                ? bloquearPedido(datos.pedidoId(), usuarioId, esPersonal)
                : ventas.bloquearVentaParaCobro(datos.ventaId(), esPersonal);

        // Se revisa la clave con el pedido o la venta ya bloqueados: un reintento simultáneo espera y la encuentra.
        Optional<PagoResponse> existente = porClave(datos.idempotencyKey());
        if (existente.isPresent()) {
            PagoResponse pago = existente.get();
            if (!cobro.esDe(pago)) {
                throw ErrorNegocio.conflicto("clave-usada", "Esa clave de idempotencia ya se usó para otro pago.");
            }
            return new ResultadoPago(pago, false);
        }

        cobro.validarPagable();
        pagoEnCurso(cobro).ifPresent(enCurso -> {
            throw ErrorNegocio.conflicto("pago-en-curso", "Ya hay un pago " + nombre(enCurso.estado()) + " ("
                    + enCurso.codigo() + "): consúltalo o cancélalo antes de intentar otro.");
        });

        EstadoPago estado = switch (datos.respuesta()) {
            case APROBAR -> EstadoPago.APROBADO;
            case RECHAZAR -> EstadoPago.RECHAZADO;
            case PENDIENTE -> EstadoPago.PENDIENTE;
            case SIN_RESPUESTA -> EstadoPago.POR_VERIFICAR;
        };
        Long id = jdbc.sql("""
                insert into intento_pago (pedido_id, venta_id, idempotency_key, estado, monto)
                values (?, ?, ?, ?, ?) returning pago_id
                """).params(cobro.pedidoId(), cobro.ventaId(), datos.idempotencyKey(), estado.name(), cobro.monto())
                .query(Long.class).single();
        auditoria.registrar(usuarioId, "PAGO_" + estado.name(), ENTIDAD, id.toString(), Map.of(
                "cobro", cobro.descripcion(), "monto", cobro.monto().toPlainString(), "simulador", datos.respuesta().name()));
        if (estado == EstadoPago.APROBADO) {
            confirmar(cobro, usuarioId);
        }
        return new ResultadoPago(obtener(id), true);
    }

    /** El simulador entrega el resultado de un intento pendiente o por verificar. */
    @Transactional
    public PagoResponse resolver(Long pagoId, ResultadoFinal resultado, Long usuarioId, boolean esPersonal) {
        PagoResponse pago = obtener(pagoId);
        Cobro cobro = cobroDe(pago, usuarioId, esPersonal);
        EstadoPago nuevo = resultado == ResultadoFinal.APROBADO ? EstadoPago.APROBADO : EstadoPago.RECHAZADO;
        cambiarEstado(pagoId, nuevo, "resolver");
        auditoria.registrar(usuarioId, "PAGO_" + nuevo.name(), ENTIDAD, pagoId.toString(),
                Map.of("cobro", cobro.descripcion(), "antes", pago.estado().name()));
        if (nuevo == EstadoPago.APROBADO) {
            confirmar(cobro, usuarioId);
        }
        return obtener(pagoId);
    }

    /** Se desiste de un intento pendiente o por verificar; la compra sigue pendiente (o su reserva vence). */
    @Transactional
    public PagoResponse cancelar(Long pagoId, Long usuarioId, boolean esPersonal) {
        PagoResponse pago = obtener(pagoId);
        Cobro cobro = cobroDe(pago, usuarioId, esPersonal);
        cambiarEstado(pagoId, EstadoPago.CANCELADO, "cancelar");
        auditoria.registrar(usuarioId, "PAGO_CANCELADO", ENTIDAD, pagoId.toString(),
                Map.of("cobro", cobro.descripcion(), "antes", pago.estado().name()));
        return obtener(pagoId);
    }

    @Transactional(readOnly = true)
    public PagoResponse obtenerPara(Long pagoId, Long usuarioId, boolean esPersonal) {
        PagoResponse pago = obtener(pagoId);
        if (!esPersonal && (pago.pedidoId() == null || !usuarioId.equals(duenoPedido(pago.pedidoId())))) {
            throw ErrorNegocio.noEncontrado("un pago", pagoId);
        }
        return pago;
    }

    // --- Apoyo ---------------------------------------------------------------------------------------

    /** Lo que se cobra: un pedido web o una venta del POS, ya bloqueado para esta transacción. */
    interface Cobro {
        Long pedidoId();

        Long ventaId();

        BigDecimal monto();

        String descripcion();

        /** @throws ErrorNegocio 409 si ya no se puede pagar (pagado, cancelado, vencido...) */
        void validarPagable();

        default boolean esDe(PagoResponse pago) {
            return java.util.Objects.equals(pago.pedidoId(), pedidoId()) && java.util.Objects.equals(pago.ventaId(), ventaId());
        }
    }

    private record CobroPedido(Long pedidoId, BigDecimal monto, String estado, boolean reservaVigente) implements Cobro {
        @Override
        public Long ventaId() {
            return null;
        }

        @Override
        public String descripcion() {
            return PedidoService.codigo(pedidoId);
        }

        @Override
        public void validarPagable() {
            if (!"PENDIENTE_PAGO".equals(estado)) {
                throw ErrorNegocio.conflicto("pedido-no-pagable", "El pedido " + descripcion() + " ya no está pendiente de pago.");
            }
            if (!reservaVigente) {
                throw ErrorNegocio.conflicto("reserva-vencida",
                        "La reserva del pedido " + descripcion() + " venció: haz un pedido nuevo.");
            }
        }
    }

    private Cobro bloquearPedido(Long pedidoId, Long usuarioId, boolean esPersonal) {
        record Fila(Long dueno, BigDecimal total, String estado) {
        }
        Fila fila = jdbc.sql("select usuario_id, total, estado from pedido where pedido_id = ? for update").param(pedidoId)
                .query((rs, n) -> new Fila(rs.getLong(1), rs.getBigDecimal(2), rs.getString(3))).optional()
                .orElseThrow(() -> ErrorNegocio.noEncontrado("un pedido", pedidoId));
        if (esPersonal || !fila.dueno().equals(usuarioId)) {
            // Un pedido web lo paga su cliente; para cualquier otro no existe.
            throw ErrorNegocio.noEncontrado("un pedido", pedidoId);
        }
        boolean vigente = jdbc.sql("""
                select count(*) > 0 from reserva_stock where pedido_id = ? and estado = 'ACTIVA' and vence_en > now()
                """).param(pedidoId).query(Boolean.class).single();
        return new CobroPedido(pedidoId, fila.total(), fila.estado(), vigente);
    }

    private Cobro cobroDe(PagoResponse pago, Long usuarioId, boolean esPersonal) {
        return pago.pedidoId() != null
                ? bloquearPedido(pago.pedidoId(), usuarioId, esPersonal)
                : ventas.bloquearVentaParaCobro(pago.ventaId(), esPersonal);
    }

    private void confirmar(Cobro cobro, Long usuarioId) {
        if (cobro.pedidoId() != null) {
            ventas.confirmarPedido(cobro.pedidoId(), usuarioId);
        } else {
            ventas.confirmarVentaPos(cobro.ventaId(), usuarioId);
        }
    }

    private Optional<PagoResponse> pagoEnCurso(Cobro cobro) {
        return jdbc.sql(SELECT + """
                 where (pedido_id = ? or venta_id = ?) and estado in ('PENDIENTE', 'POR_VERIFICAR', 'APROBADO')
                 order by pago_id limit 1
                """).params(cobro.pedidoId(), cobro.ventaId()).query((rs, n) -> desde(rs)).optional();
    }

    /** Solo un intento pendiente o por verificar puede cambiar; si ya cambió, 409 con su estado actual. */
    private void cambiarEstado(Long pagoId, EstadoPago nuevo, String accion) {
        int actualizados = jdbc.sql("""
                update intento_pago set estado = ? where pago_id = ? and estado in ('PENDIENTE', 'POR_VERIFICAR')
                """).params(nuevo.name(), pagoId).update();
        if (actualizados == 0) {
            PagoResponse actual = obtener(pagoId);
            throw ErrorNegocio.conflicto("estado-pago", "El pago " + actual.codigo() + " está " + nombre(actual.estado())
                    + ": solo se puede " + accion + " un pago pendiente o por verificar.");
        }
    }

    static final String SELECT = """
            select pago_id, estado, monto, pedido_id, venta_id, idempotency_key, creado_en from intento_pago
            """;

    private PagoResponse obtener(Long id) {
        return jdbc.sql(SELECT + " where pago_id = ?").param(id).query((rs, n) -> desde(rs)).optional()
                .orElseThrow(() -> ErrorNegocio.noEncontrado("un pago", id));
    }

    private Optional<PagoResponse> porClave(UUID clave) {
        return jdbc.sql(SELECT + " where idempotency_key = ?").param(clave).query((rs, n) -> desde(rs)).optional();
    }

    private Long duenoPedido(Long pedidoId) {
        return jdbc.sql("select usuario_id from pedido where pedido_id = ?").param(pedidoId).query(Long.class).single();
    }

    static PagoResponse desde(java.sql.ResultSet rs) throws java.sql.SQLException {
        long id = rs.getLong(1);
        return new PagoResponse(id, codigo(id), EstadoPago.valueOf(rs.getString(2)), rs.getBigDecimal(3),
                (Long) rs.getObject(4), (Long) rs.getObject(5), rs.getObject(6, UUID.class), rs.getTimestamp(7).toInstant());
    }

    static String nombre(EstadoPago estado) {
        return switch (estado) {
            case PENDIENTE -> "pendiente";
            case APROBADO -> "aprobado";
            case RECHAZADO -> "rechazado";
            case POR_VERIFICAR -> "por verificar";
            case CANCELADO -> "cancelado";
        };
    }

    /** Código legible del intento: PAG-000012. */
    static String codigo(Long id) {
        return "PAG-%06d".formatted(id);
    }
}
