package cl.nexusstock.backend.inventario;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cl.nexusstock.backend.auditoria.AuditoriaService;
import cl.nexusstock.backend.catalogo.CatalogoDtos.PaginaResponse;
import cl.nexusstock.backend.comun.ErrorNegocio;
import cl.nexusstock.backend.inventario.InventarioDtos.ProductoResumen;
import cl.nexusstock.backend.inventario.InventarioDtos.UbicacionResponse;
import cl.nexusstock.backend.inventario.TransferenciaDtos.EstadoTransferencia;
import cl.nexusstock.backend.inventario.TransferenciaDtos.LineaRequest;
import cl.nexusstock.backend.inventario.TransferenciaDtos.LineaResponse;
import cl.nexusstock.backend.inventario.TransferenciaDtos.TransferenciaRequest;
import cl.nexusstock.backend.inventario.TransferenciaDtos.TransferenciaResponse;

/**
 * Transferencias entre ubicaciones (HU-04, RF-04 y RF-05; informe, sección 7.2).
 *
 * <ol>
 *   <li><b>Preparada:</b> se valida que el origen tenga stock, sin moverlo todavía.</li>
 *   <li><b>Enviada:</b> el stock sale del origen (actualización condicional) y queda en tránsito;
 *       las unidades serializadas pasan a {@code EN_TRANSITO}.</li>
 *   <li><b>Recibida:</b> el destino confirma y el stock entra ahí.</li>
 * </ol>
 * Cada cambio de estado es condicional ({@code where estado = ...}): dos personas no pueden enviar ni
 * recibir la misma transferencia dos veces. Los movimientos llevan como referencia el código TRF.
 */
@Service
public class TransferenciaService {

    private static final String ENTIDAD = "transferencia";

    private static final String SELECT_CABECERA = """
            select t.transferencia_id, t.estado, t.creado_en, t.recibido_en,
                   o.ubicacion_id, o.nombre, o.tipo, d.ubicacion_id, d.nombre, d.tipo, us.nombre
              from transferencia t
              join ubicacion o on o.ubicacion_id = t.origen_id
              join ubicacion d on d.ubicacion_id = t.destino_id
              join usuario us on us.usuario_id = t.usuario_id
            """;

    private final JdbcClient jdbc;
    private final OperacionesStock stock;
    private final AuditoriaService auditoria;

    public TransferenciaService(JdbcClient jdbc, OperacionesStock stock, AuditoriaService auditoria) {
        this.jdbc = jdbc;
        this.stock = stock;
        this.auditoria = auditoria;
    }

    /** Transferencias, de la más reciente a la más antigua; opcionalmente de un solo estado. */
    @Transactional(readOnly = true)
    public PaginaResponse<TransferenciaResponse> listar(EstadoTransferencia estado, int pagina, int tamano) {
        int tamanoReal = Math.clamp(tamano, 1, InventarioService.TAMANO_MAXIMO_PAGINA);
        int paginaReal = Math.max(pagina, 0);
        String filtroEstado = estado == null ? null : estado.name();
        String filtro = " where (cast(:estado as text) is null or t.estado = :estado)";
        long total = jdbc.sql("select count(*) from transferencia t" + filtro)
                .param("estado", filtroEstado).query(Long.class).single();
        List<Cabecera> cabeceras = jdbc.sql(SELECT_CABECERA + filtro
                        + " order by t.creado_en desc, t.transferencia_id desc limit :limite offset :desde")
                .param("estado", filtroEstado).param("limite", tamanoReal).param("desde", (long) paginaReal * tamanoReal)
                .query((rs, n) -> cabeceraDesde(rs)).list();
        List<TransferenciaResponse> contenido = completar(cabeceras);
        return new PaginaResponse<>(contenido, paginaReal, tamanoReal, total, (int) Math.ceilDiv(total, tamanoReal));
    }

    @Transactional(readOnly = true)
    public TransferenciaResponse obtener(Long id) {
        return completar(List.of(cabecera(id))).getFirst();
    }

    @Transactional
    public TransferenciaResponse crear(TransferenciaRequest datos, Long usuarioId) {
        UbicacionResponse origen = stock.ubicacion(datos.origenId());
        UbicacionResponse destino = stock.ubicacion(datos.destinoId());
        if (origen.id().equals(destino.id())) {
            throw ErrorNegocio.datoInvalido("mismo-origen-destino", "El origen y el destino deben ser distintos.");
        }

        record Linea(ProductoResumen producto, int cantidad, Map<String, Long> unidades) {
        }
        List<Linea> lineas = new ArrayList<>();
        Set<Long> productos = new HashSet<>();
        for (LineaRequest linea : datos.lineas()) {
            ProductoResumen producto = stock.producto(linea.productoId());
            if (!productos.add(producto.id())) {
                throw ErrorNegocio.datoInvalido("producto-repetido",
                        "El producto " + producto.sku() + " está dos veces: indícalo en una sola línea.");
            }
            List<String> series = OperacionesStock.series(linea.numerosSerie());
            int cantidad = OperacionesStock.cantidad(producto, linea.cantidad(), series);
            if (producto.serializado()) {
                lineas.add(new Linea(producto, cantidad, stock.bloquearUnidadesDisponibles(producto.id(), origen, series)));
            } else {
                int disponible = stock.disponible(producto.id(), origen.id());
                if (disponible < cantidad) {
                    throw OperacionesStock.sinStock(producto, origen, disponible, cantidad);
                }
                lineas.add(new Linea(producto, cantidad, Map.of()));
            }
        }

        Long id = jdbc.sql("""
                insert into transferencia (origen_id, destino_id, usuario_id) values (?, ?, ?)
                returning transferencia_id
                """).params(origen.id(), destino.id(), usuarioId).query(Long.class).single();
        int unidades = 0;
        for (Linea linea : lineas) {
            if (linea.unidades().isEmpty()) {
                insertarDetalle(id, linea.producto().id(), null, linea.cantidad());
            } else {
                linea.unidades().values().forEach(unidad -> insertarDetalle(id, linea.producto().id(), unidad, 1));
            }
            unidades += linea.cantidad();
        }
        auditoria.registrar(usuarioId, "TRANSFERENCIA_CREADA", ENTIDAD, id.toString(), Map.of(
                "origen", origen.nombre(), "destino", destino.nombre(),
                "productos", Integer.toString(lineas.size()), "unidades", Integer.toString(unidades)));
        return obtener(id);
    }

    /** El stock sale del origen y queda en tránsito. Si algún producto ya no alcanza, no se envía nada. */
    @Transactional
    public TransferenciaResponse enviar(Long id, Long usuarioId) {
        Cabecera transferencia = cambiarEstado(id, EstadoTransferencia.PREPARADA, EstadoTransferencia.ENVIADA, "enviar", "");
        String codigo = codigo(id);
        for (Grupo grupo : agrupar(detalles(id))) {
            if (grupo.series().isEmpty()) {
                stock.restar(grupo.producto(), transferencia.origen(), grupo.cantidad());
                stock.movimiento(grupo.producto().id(), transferencia.origen().id(), null, "TRANSFERENCIA_SALIDA",
                        grupo.cantidad(), null, codigo, usuarioId);
            } else {
                Map<String, Long> unidades = stock.bloquearUnidadesDisponibles(grupo.producto().id(),
                        transferencia.origen(), grupo.series());
                stock.restar(grupo.producto(), transferencia.origen(), unidades.size());
                stock.cambiarUnidades(unidades.values(), "EN_TRANSITO", transferencia.origen().id());
                for (Long unidad : unidades.values()) {
                    stock.movimiento(grupo.producto().id(), transferencia.origen().id(), unidad, "TRANSFERENCIA_SALIDA",
                            1, null, codigo, usuarioId);
                }
            }
        }
        auditoria.registrar(usuarioId, "TRANSFERENCIA_ENVIADA", ENTIDAD, id.toString(),
                Map.of("origen", transferencia.origen().nombre(), "destino", transferencia.destino().nombre()));
        return obtener(id);
    }

    /** El destino confirma la llegada: el stock entra ahí y las unidades quedan disponibles en el destino. */
    @Transactional
    public TransferenciaResponse recibir(Long id, Long usuarioId) {
        Cabecera transferencia = cambiarEstado(id, EstadoTransferencia.ENVIADA, EstadoTransferencia.RECIBIDA, "recibir",
                ", recibido_en = now()");
        String codigo = codigo(id);
        for (Detalle detalle : detalles(id)) {
            stock.sumar(detalle.producto().id(), transferencia.destino().id(), detalle.cantidad());
            if (detalle.unidadId() != null) {
                stock.cambiarUnidades(List.of(detalle.unidadId()), "DISPONIBLE", transferencia.destino().id());
            }
            stock.movimiento(detalle.producto().id(), transferencia.destino().id(), detalle.unidadId(),
                    "TRANSFERENCIA_ENTRADA", detalle.cantidad(), null, codigo, usuarioId);
        }
        auditoria.registrar(usuarioId, "TRANSFERENCIA_RECIBIDA", ENTIDAD, id.toString(),
                Map.of("origen", transferencia.origen().nombre(), "destino", transferencia.destino().nombre()));
        return obtener(id);
    }

    /** Solo una transferencia preparada se anula: todavía no movió stock. */
    @Transactional
    public TransferenciaResponse anular(Long id, Long usuarioId) {
        Cabecera transferencia = cambiarEstado(id, EstadoTransferencia.PREPARADA, EstadoTransferencia.ANULADA, "anular", "");
        auditoria.registrar(usuarioId, "TRANSFERENCIA_ANULADA", ENTIDAD, id.toString(),
                Map.of("origen", transferencia.origen().nombre(), "destino", transferencia.destino().nombre()));
        return obtener(id);
    }

    // --- Apoyo ---------------------------------------------------------------------------------------

    private record Cabecera(Long id, EstadoTransferencia estado, Instant creadaEn, Instant recibidaEn,
            UbicacionResponse origen, UbicacionResponse destino, String creadaPor) {
    }

    private record Detalle(ProductoResumen producto, Long unidadId, String serie, int cantidad) {
    }

    private record Grupo(ProductoResumen producto, int cantidad, List<String> series) {
    }

    /**
     * Cambia el estado solo si la transferencia está en el estado esperado. Si otra persona ya la
     * cambió, la actualización no encuentra la fila y se responde 409.
     */
    private Cabecera cambiarEstado(Long id, EstadoTransferencia esperado, EstadoTransferencia nuevo, String accion,
            String columnasExtra) {
        int actualizadas = jdbc.sql("update transferencia set estado = :nuevo" + columnasExtra
                        + " where transferencia_id = :id and estado = :esperado")
                .param("nuevo", nuevo.name()).param("id", id).param("esperado", esperado.name()).update();
        Cabecera actual = cabecera(id);
        if (actualizadas == 0) {
            throw ErrorNegocio.conflicto("estado-transferencia", "La transferencia " + codigo(id) + " está "
                    + actual.estado().name().toLowerCase() + ": solo se puede " + accion + " una transferencia "
                    + esperado.name().toLowerCase() + ".");
        }
        return actual;
    }

    private Cabecera cabecera(Long id) {
        return jdbc.sql(SELECT_CABECERA + " where t.transferencia_id = ?").param(id)
                .query((rs, n) -> cabeceraDesde(rs)).optional()
                .orElseThrow(() -> ErrorNegocio.noEncontrado("una transferencia", id));
    }

    private List<Detalle> detalles(Long id) {
        return jdbc.sql("""
                select p.producto_id, p.sku, p.nombre, p.serializado, p.activo, d.unidad_id, s.numero_serie, d.cantidad
                  from detalle_transferencia d
                  join producto p on p.producto_id = d.producto_id
                  left join unidad_serializada s on s.unidad_id = d.unidad_id
                 where d.transferencia_id = ?
                 order by p.nombre, s.numero_serie
                """).param(id)
                .query((rs, n) -> new Detalle(new ProductoResumen(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getBoolean(4), rs.getBoolean(5)), (Long) rs.getObject(6), rs.getString(7), rs.getInt(8)))
                .list();
    }

    /** Agrupa las líneas por producto (las serializadas vienen una por unidad). */
    private static List<Grupo> agrupar(List<Detalle> detalles) {
        Map<Long, List<Detalle>> porProducto = new LinkedHashMap<>();
        detalles.forEach(d -> porProducto.computeIfAbsent(d.producto().id(), k -> new ArrayList<>()).add(d));
        return porProducto.values().stream()
                .map(grupo -> new Grupo(grupo.getFirst().producto(),
                        grupo.stream().mapToInt(Detalle::cantidad).sum(),
                        grupo.stream().map(Detalle::serie).filter(java.util.Objects::nonNull).toList()))
                .toList();
    }

    private List<TransferenciaResponse> completar(List<Cabecera> cabeceras) {
        List<TransferenciaResponse> respuesta = new ArrayList<>();
        for (Cabecera c : cabeceras) {
            List<LineaResponse> lineas = agrupar(detalles(c.id())).stream()
                    .map(g -> new LineaResponse(g.producto(), g.cantidad(), g.series())).toList();
            int unidades = lineas.stream().mapToInt(LineaResponse::cantidad).sum();
            respuesta.add(new TransferenciaResponse(c.id(), codigo(c.id()), c.estado(), c.origen(), c.destino(),
                    c.creadaPor(), c.creadaEn(), c.recibidaEn(), unidades, lineas));
        }
        return respuesta;
    }

    private void insertarDetalle(Long transferenciaId, Long productoId, Long unidadId, int cantidad) {
        jdbc.sql("insert into detalle_transferencia (transferencia_id, producto_id, unidad_id, cantidad) values (?, ?, ?, ?)")
                .params(transferenciaId, productoId, unidadId, cantidad).update();
    }

    private static Cabecera cabeceraDesde(java.sql.ResultSet rs) throws java.sql.SQLException {
        java.sql.Timestamp recibida = rs.getTimestamp(4);
        return new Cabecera(rs.getLong(1), EstadoTransferencia.valueOf(rs.getString(2)), rs.getTimestamp(3).toInstant(),
                recibida == null ? null : recibida.toInstant(),
                new UbicacionResponse(rs.getLong(5), rs.getString(6), rs.getString(7)),
                new UbicacionResponse(rs.getLong(8), rs.getString(9), rs.getString(10)), rs.getString(11));
    }

    /** Código legible para personas y para la referencia de los movimientos: TRF-000012. */
    static String codigo(Long id) {
        return "TRF-%06d".formatted(id);
    }
}
