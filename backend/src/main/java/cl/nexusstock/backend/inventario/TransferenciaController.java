package cl.nexusstock.backend.inventario;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import cl.nexusstock.backend.catalogo.CatalogoDtos.PaginaResponse;
import cl.nexusstock.backend.inventario.TransferenciaDtos.EstadoTransferencia;
import cl.nexusstock.backend.inventario.TransferenciaDtos.TransferenciaRequest;
import cl.nexusstock.backend.inventario.TransferenciaDtos.TransferenciaResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * Transferencias entre bodega y tienda (HU-04). Bodega, supervisión y administración las crean,
 * envían y anulan; cualquier persona del personal confirma la recepción en el destino.
 */
@RestController
@RequestMapping("/api/transferencias")
@Tag(name = "Transferencias", description = "Traslados entre ubicaciones: preparada → enviada → recibida (HU-04).")
public class TransferenciaController {

    private static final String PROBLEMA = "application/problem+json";

    private final TransferenciaService transferencias;

    public TransferenciaController(TransferenciaService transferencias) {
        this.transferencias = transferencias;
    }

    @Operation(summary = "Listar transferencias", description = "De la más reciente a la más antigua; filtro opcional por estado.")
    @GetMapping
    @PreAuthorize(InventarioController.PERSONAL)
    public PaginaResponse<TransferenciaResponse> listar(
            @RequestParam(required = false) EstadoTransferencia estado,
            @RequestParam(defaultValue = "0") int pagina,
            @RequestParam(defaultValue = "20") int tamano) {
        return transferencias.listar(estado, pagina, tamano);
    }

    @Operation(summary = "Obtener una transferencia")
    @GetMapping("/{id}")
    @PreAuthorize(InventarioController.PERSONAL)
    public TransferenciaResponse obtener(@PathVariable Long id) {
        return transferencias.obtener(id);
    }

    @Operation(summary = "Crear transferencia",
            description = "Queda preparada si el origen tiene stock disponible; el stock aún no se mueve.")
    @ApiResponse(responseCode = "201", description = "Transferencia preparada")
    @ApiResponse(responseCode = "409", description = "Stock insuficiente o unidad no disponible en el origen", content = @Content(mediaType = PROBLEMA))
    @ApiResponse(responseCode = "422", description = "Origen igual al destino, producto repetido o inexistente", content = @Content(mediaType = PROBLEMA))
    @PostMapping
    @PreAuthorize(InventarioController.OPERACION_BODEGA)
    @ResponseStatus(HttpStatus.CREATED)
    public TransferenciaResponse crear(@Valid @RequestBody TransferenciaRequest datos, @AuthenticationPrincipal Jwt token) {
        return transferencias.crear(datos, usuario(token));
    }

    @Operation(summary = "Enviar transferencia", description = "El stock sale del origen y queda en tránsito.")
    @ApiResponse(responseCode = "409", description = "Ya no está preparada, o el origen ya no tiene stock suficiente", content = @Content(mediaType = PROBLEMA))
    @PostMapping("/{id}/enviar")
    @PreAuthorize(InventarioController.OPERACION_BODEGA)
    public TransferenciaResponse enviar(@PathVariable Long id, @AuthenticationPrincipal Jwt token) {
        return transferencias.enviar(id, usuario(token));
    }

    @Operation(summary = "Confirmar recepción", description = "El stock entra al destino. Cualquier persona del personal puede confirmarla.")
    @ApiResponse(responseCode = "409", description = "No está enviada (por ejemplo, ya se recibió)", content = @Content(mediaType = PROBLEMA))
    @PostMapping("/{id}/recibir")
    @PreAuthorize(InventarioController.PERSONAL)
    public TransferenciaResponse recibir(@PathVariable Long id, @AuthenticationPrincipal Jwt token) {
        return transferencias.recibir(id, usuario(token));
    }

    @Operation(summary = "Anular transferencia", description = "Solo si está preparada.")
    @ApiResponse(responseCode = "409", description = "Ya fue enviada o recibida", content = @Content(mediaType = PROBLEMA))
    @PostMapping("/{id}/anular")
    @PreAuthorize(InventarioController.OPERACION_BODEGA)
    public TransferenciaResponse anular(@PathVariable Long id, @AuthenticationPrincipal Jwt token) {
        return transferencias.anular(id, usuario(token));
    }

    private static Long usuario(Jwt token) {
        return Long.valueOf(token.getSubject());
    }
}
