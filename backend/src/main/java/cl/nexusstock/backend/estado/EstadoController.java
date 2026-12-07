package cl.nexusstock.backend.estado;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import java.time.OffsetDateTime;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Verificación del Sprint 0: confirma que la API responde y que puede consultar PostgreSQL.
 */
@RestController
@Tag(name = "Estado", description = "Salud del sistema, sin autenticación.")
@RequestMapping("/api/estado")
public class EstadoController {

    private static final String NOMBRE_SISTEMA = "NEXUS STOCK 360";

    private final JdbcTemplate jdbc;

    public EstadoController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    @Operation(summary = "Estado del backend y de la base de datos")
    @SecurityRequirements
    public EstadoResponse consultarEstado() {
        String versionBaseDatos = jdbc.queryForObject("select current_setting('server_version')", String.class);
        return new EstadoResponse(NOMBRE_SISTEMA, "ok", "PostgreSQL " + versionBaseDatos, OffsetDateTime.now());
    }
}
