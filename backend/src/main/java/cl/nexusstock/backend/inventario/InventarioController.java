package cl.nexusstock.backend.inventario;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import cl.nexusstock.backend.catalogo.CatalogoDtos.PaginaResponse;
import cl.nexusstock.backend.inventario.InventarioDtos.MovimientoRequest;
import cl.nexusstock.backend.inventario.InventarioDtos.MovimientoResponse;
import cl.nexusstock.backend.inventario.InventarioDtos.RegistroResponse;
import cl.nexusstock.backend.inventario.InventarioDtos.SaldoResponse;
import cl.nexusstock.backend.inventario.InventarioDtos.UbicacionResponse;
import cl.nexusstock.backend.inventario.InventarioDtos.UnidadResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * Inventario por ubicación (HU-03). El personal de la tienda consulta; bodega, supervisión y
 * administración registran recepciones y salidas; solo supervisión y administración ajustan.
 */
@RestController
@RequestMapping("/api")
@Tag(name = "Inventario", description = "Saldos por ubicación, movimientos y unidades con número de serie (HU-03).")
public class InventarioController {

    static final String PERSONAL = "hasAnyRole('ADMINISTRADOR', 'SUPERVISOR', 'VENDEDOR', 'BODEGUERO')";
    static final String OPERACION_BODEGA = "hasAnyRole('ADMINISTRADOR', 'SUPERVISOR', 'BODEGUERO')";
    private static final String PROBLEMA = "application/problem+json";

    private final InventarioService inventario;

    public InventarioController(InventarioService inventario) {
        this.inventario = inventario;
    }

    @Operation(summary = "Listar ubicaciones", description = "Tienda y bodega.")
    @GetMapping("/ubicaciones")
    @PreAuthorize(PERSONAL)
    public List<UbicacionResponse> ubicaciones() {
        return inventario.ubicaciones();
    }

    @Operation(summary = "Consultar stock",
            description = "Saldo por producto y ubicación: físico, reservado, asignado a cupos offline y disponible. "
                    + "Busca por SKU o nombre sin distinguir tildes. Paginado: tamano máximo 100.")
    @GetMapping("/inventario")
    @PreAuthorize(PERSONAL)
    public PaginaResponse<SaldoResponse> saldos(
            @RequestParam(required = false) String texto,
            @RequestParam(required = false) Long ubicacionId,
            @RequestParam(defaultValue = "0") int pagina,
            @RequestParam(defaultValue = "20") int tamano) {
        return inventario.saldos(texto, ubicacionId, pagina, tamano);
    }

    @Operation(summary = "Unidades disponibles de un producto serializado en una ubicación")
    @GetMapping("/inventario/unidades")
    @PreAuthorize(PERSONAL)
    public List<UnidadResponse> unidades(@RequestParam Long productoId, @RequestParam Long ubicacionId) {
        return inventario.unidadesDisponibles(productoId, ubicacionId);
    }

    @Operation(summary = "Historial de movimientos",
            description = "Del más reciente al más antiguo. Los movimientos no se modifican ni se borran.")
    @GetMapping("/inventario/movimientos")
    @PreAuthorize(PERSONAL)
    public PaginaResponse<MovimientoResponse> movimientos(
            @RequestParam(required = false) Long productoId,
            @RequestParam(required = false) Long ubicacionId,
            @RequestParam(defaultValue = "0") int pagina,
            @RequestParam(defaultValue = "20") int tamano) {
        return inventario.movimientos(productoId, ubicacionId, pagina, tamano);
    }

    @Operation(summary = "Registrar recepción, salida o ajuste",
            description = "ENTRADA y SALIDA: bodega, supervisión o administración. AJUSTE_POSITIVO y AJUSTE_NEGATIVO: "
                    + "solo supervisión o administración. Salidas y ajustes exigen motivo. Productos serializados: "
                    + "un número de serie por unidad.")
    @ApiResponse(responseCode = "201", description = "Movimiento registrado; devuelve el saldo resultante")
    @ApiResponse(responseCode = "409", description = "Stock disponible insuficiente, número de serie ya registrado o unidad no disponible",
            content = @Content(mediaType = PROBLEMA))
    @ApiResponse(responseCode = "422", description = "Producto o ubicación inexistente, producto desactivado, falta el motivo o las series no corresponden",
            content = @Content(mediaType = PROBLEMA))
    @PostMapping("/inventario/movimientos")
    @PreAuthorize(OPERACION_BODEGA)
    @ResponseStatus(HttpStatus.CREATED)
    public RegistroResponse registrar(@Valid @RequestBody MovimientoRequest datos, Authentication autenticacion) {
        Jwt token = (Jwt) autenticacion.getPrincipal();
        boolean puedeAjustar = autenticacion.getAuthorities().stream()
                .anyMatch(rol -> "ROLE_SUPERVISOR".equals(rol.getAuthority())
                        || "ROLE_ADMINISTRADOR".equals(rol.getAuthority()));
        return inventario.registrar(datos, Long.valueOf(token.getSubject()), puedeAjustar);
    }
}
