package cl.nexusstock.backend.auditoria;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registra acciones en la tabla {@code auditoria} (informe, sección 14.3).
 * La tabla es inmutable: un trigger impide modificar o borrar registros.
 * Nunca se deben incluir contraseñas, tokens ni datos de pago en el detalle.
 */
@Service
public class AuditoriaService {

    private final JdbcTemplate jdbc;

    public AuditoriaService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Agrega un registro dentro de la transacción en curso: si la operación se revierte,
     * su auditoría también, así nunca queda registrada una acción que no ocurrió.
     *
     * @param usuarioId responsable de la acción; {@code null} si no se pudo identificar
     * @param accion    qué ocurrió, por ejemplo {@code LOGIN_EXITOSO}
     * @param entidad   tabla o concepto afectado, por ejemplo {@code usuario}
     * @param entidadId identificador del registro afectado
     * @param detalle   contexto adicional (pares texto-texto), se guarda como JSONB
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void registrar(Long usuarioId, String accion, String entidad, String entidadId, Map<String, String> detalle) {
        Map<String, String> datos = new LinkedHashMap<>(detalle);
        StringJoiner pares = new StringJoiner(", ", "jsonb_build_object(", ")");
        List<Object> parametros = new ArrayList<>(List.of(usuarioId == null ? "" : usuarioId, accion, entidad, entidadId));
        datos.forEach((clave, valor) -> {
            pares.add("?::text, ?::text");
            parametros.add(clave);
            parametros.add(valor);
        });
        jdbc.update("""
                insert into auditoria (usuario_id, accion, entidad, entidad_id, detalle)
                values (nullif(?::text, '')::bigint, ?, ?, ?, %s)
                """.formatted(pares), parametros.toArray());
    }
}
