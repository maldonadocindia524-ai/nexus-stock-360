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
import cl.nexusstock.backend.inventario.PedidoDtos.PedidoRequest;
import cl.nexusstock.backend.inventario.PedidoDtos.PedidoResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * Pedidos web con reserva de stock (HU-05). El cliente crea, consulta y cancela sus pedidos; el
 * personal puede consultar cualquiera. El pago y la confirmación llegan con HU-10.
 */
@RestController
@RequestMapping("/api/pedidos")
@Tag(name = "Pedidos", description = "Compra web: el pedido reserva el stock hasta que se paga o vence (HU-05).")
public class PedidoController {

    private static final String PROBLEMA = "application/problem+json";
    private static final String CLIENTE = "hasRole('CLIENTE')";

    private final PedidoService pedidos;

    public PedidoController(PedidoService pedidos) {
        this.pedidos = pedidos;
    }

    @Operation(summary = "Crear pedido y reservar el stock",
            description = "Reserva cada producto (bodega primero, después tienda) por 15 minutos. Si algún producto no "
                    + "alcanza, no se reserva nada. El precio lo fija el servidor.")
    @ApiResponse(responseCode = "201", description = "Pedido pendiente de pago, con su stock reservado")
    @ApiResponse(responseCode = "409", description = "Stock insuficiente: otro cliente o canal lo tomó antes", content = @Content(mediaType = PROBLEMA))
    @ApiResponse(responseCode = "422", description = "Producto inexistente, desactivado o repetido", content = @Content(mediaType = PROBLEMA))
    @PostMapping
    @PreAuthorize(CLIENTE)
    @ResponseStatus(HttpStatus.CREATED)
    public PedidoResponse crear(@Valid @RequestBody PedidoRequest datos, @AuthenticationPrincipal Jwt token) {
        return pedidos.crear(datos, usuario(token));
    }

    @Operation(summary = "Mis pedidos", description = "Pedidos del cliente que inició sesión, del más reciente al más antiguo.")
    @GetMapping("/mios")
    @PreAuthorize(CLIENTE)
    public PaginaResponse<PedidoResponse> mios(@AuthenticationPrincipal Jwt token,
            @RequestParam(defaultValue = "0") int pagina, @RequestParam(defaultValue = "10") int tamano) {
        return pedidos.listarDe(usuario(token), pagina, tamano);
    }

    @Operation(summary = "Obtener un pedido", description = "El cliente solo ve sus pedidos; el personal, cualquiera.")
    @GetMapping("/{id}")
    public PedidoResponse obtener(@PathVariable Long id, @AuthenticationPrincipal Jwt token) {
        boolean esPersonal = !"CLIENTE".equals(token.getClaimAsString("rol"));
        return pedidos.obtenerPara(id, usuario(token), esPersonal);
    }

    @Operation(summary = "Cancelar pedido", description = "Solo si está pendiente de pago; el stock reservado vuelve a estar disponible.")
    @ApiResponse(responseCode = "409", description = "Ya no está pendiente de pago (pagado, cancelado o expirado)", content = @Content(mediaType = PROBLEMA))
    @PostMapping("/{id}/cancelar")
    @PreAuthorize(CLIENTE)
    public PedidoResponse cancelar(@PathVariable Long id, @AuthenticationPrincipal Jwt token) {
        return pedidos.cancelar(id, usuario(token));
    }

    private static Long usuario(Jwt token) {
        return Long.valueOf(token.getSubject());
    }
}
