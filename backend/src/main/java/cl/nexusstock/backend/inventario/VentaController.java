package cl.nexusstock.backend.inventario;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import cl.nexusstock.backend.catalogo.CatalogoDtos.PaginaResponse;
import cl.nexusstock.backend.inventario.VentaDtos.DispositivoResponse;
import cl.nexusstock.backend.inventario.VentaDtos.VentaRequest;
import cl.nexusstock.backend.inventario.VentaDtos.VentaResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * Venta presencial en el POS (HU-09). El vendedor, la supervisión y la administración venden y anulan;
 * cualquier persona del personal consulta las ventas y su comprobante interno. El cobro se hace con
 * {@code POST /api/pagos} indicando {@code ventaId} (HU-10).
 */
@RestController
@Tag(name = "Ventas", description = "Venta presencial en el POS con comprobante interno (HU-09).")
public class VentaController {

    private static final String PROBLEMA = "application/problem+json";
    static final String VENTA = "hasAnyRole('ADMINISTRADOR', 'SUPERVISOR', 'VENDEDOR')";

    private final VentaService ventas;

    public VentaController(VentaService ventas) {
        this.ventas = ventas;
    }

    @Operation(summary = "Puntos de venta", description = "Dispositivos POS activos y la ubicación de la que descuenta cada uno.")
    @GetMapping("/api/pos/dispositivos")
    @PreAuthorize(InventarioController.PERSONAL)
    public List<DispositivoResponse> dispositivos() {
        return ventas.dispositivos();
    }

    @Operation(summary = "Registrar venta presencial",
            description = "Aparta el stock en la ubicación del POS y deja la venta pendiente de pago con su total calculado "
                    + "por el servidor. En productos con número de serie se indican las unidades que se entregan. Si algún "
                    + "producto no alcanza, no se aparta nada. Se cobra con POST /api/pagos (ventaId).")
    @ApiResponse(responseCode = "201", description = "Venta pendiente de pago, con su stock apartado")
    @ApiResponse(responseCode = "409", description = "Stock insuficiente o unidad no disponible en la tienda", content = @Content(mediaType = PROBLEMA))
    @ApiResponse(responseCode = "422", description = "POS o producto inexistente, desactivado o repetido; números de serie mal indicados", content = @Content(mediaType = PROBLEMA))
    @PostMapping("/api/ventas")
    @PreAuthorize(VENTA)
    @ResponseStatus(HttpStatus.CREATED)
    public VentaResponse crear(@Valid @RequestBody VentaRequest datos, @AuthenticationPrincipal Jwt token) {
        return ventas.crear(datos, usuario(token));
    }

    @Operation(summary = "Listar ventas", description = "De la más reciente a la más antigua; opcionalmente las de un POS.")
    @GetMapping("/api/ventas")
    @PreAuthorize(InventarioController.PERSONAL)
    public PaginaResponse<VentaResponse> listar(@RequestParam(required = false) Long dispositivoId,
            @RequestParam(defaultValue = "0") int pagina, @RequestParam(defaultValue = "10") int tamano) {
        return ventas.listar(dispositivoId, pagina, tamano);
    }

    @Operation(summary = "Comprobante interno de una venta", description = "Fecha, vendedor, POS, productos, total y estado del pago.")
    @GetMapping("/api/ventas/{id}")
    @PreAuthorize(InventarioController.PERSONAL)
    public VentaResponse obtener(@PathVariable Long id) {
        return ventas.obtener(id);
    }

    @Operation(summary = "Anular venta pendiente", description = "Solo una venta del POS pendiente de pago y sin un pago en curso; "
            + "el stock apartado vuelve a estar disponible.")
    @ApiResponse(responseCode = "409", description = "Ya confirmada o anulada, o con un pago en curso", content = @Content(mediaType = PROBLEMA))
    @PostMapping("/api/ventas/{id}/anular")
    @PreAuthorize(VENTA)
    public VentaResponse anular(@PathVariable Long id, @AuthenticationPrincipal Jwt token) {
        return ventas.anular(id, usuario(token));
    }

    private static Long usuario(Jwt token) {
        return Long.valueOf(token.getSubject());
    }
}
