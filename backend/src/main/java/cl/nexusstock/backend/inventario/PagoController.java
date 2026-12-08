package cl.nexusstock.backend.inventario;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import cl.nexusstock.backend.inventario.PagoDtos.PagoRequest;
import cl.nexusstock.backend.inventario.PagoDtos.PagoResponse;
import cl.nexusstock.backend.inventario.PagoDtos.ResolucionRequest;
import cl.nexusstock.backend.inventario.PagoDtos.ResultadoPago;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * Simulador de pagos (HU-10). El cliente paga sus pedidos web; el personal, las ventas del POS. Los
 * permisos se revisan en el servicio según quién es el dueño de lo que se paga.
 */
@RestController
@RequestMapping("/api/pagos")
@Tag(name = "Pagos", description = "Simulador de pagos de uso académico: no procesa dinero ni recibe datos de tarjeta (HU-10).")
public class PagoController {

    private static final String PROBLEMA = "application/problem+json";

    private final PagoService pagos;

    public PagoController(PagoService pagos) {
        this.pagos = pagos;
    }

    @Operation(summary = "Pagar (simulado)",
            description = "Crea un intento con la clave de idempotencia indicada y aplica la respuesta elegida para el simulador. "
                    + "Si la clave ya existe para lo mismo, devuelve ese intento (200) sin cobrar de nuevo.")
    @ApiResponse(responseCode = "201", description = "Intento creado")
    @ApiResponse(responseCode = "200", description = "La clave ya existía: es el mismo intento")
    @ApiResponse(responseCode = "409", description = "Ya pagado, reserva vencida, pago en curso o clave usada para otro cobro", content = @Content(mediaType = PROBLEMA))
    @PostMapping
    public ResponseEntity<PagoResponse> crear(@Valid @RequestBody PagoRequest datos, @AuthenticationPrincipal Jwt token) {
        ResultadoPago resultado = pagos.crear(datos, usuario(token), esPersonal(token));
        return ResponseEntity.status(resultado.nuevo() ? HttpStatus.CREATED : HttpStatus.OK).body(resultado.pago());
    }

    @Operation(summary = "Obtener un pago")
    @GetMapping("/{id}")
    public PagoResponse obtener(@PathVariable Long id, @AuthenticationPrincipal Jwt token) {
        return pagos.obtenerPara(id, usuario(token), esPersonal(token));
    }

    @Operation(summary = "Resolver un pago pendiente o por verificar",
            description = "El simulador entrega el resultado del mismo intento; si se aprueba, la compra se confirma y el stock se descuenta.")
    @ApiResponse(responseCode = "409", description = "El pago ya no está pendiente ni por verificar", content = @Content(mediaType = PROBLEMA))
    @PostMapping("/{id}/resolver")
    public PagoResponse resolver(@PathVariable Long id, @Valid @RequestBody ResolucionRequest datos, @AuthenticationPrincipal Jwt token) {
        return pagos.resolver(id, datos.resultado(), usuario(token), esPersonal(token));
    }

    @Operation(summary = "Cancelar un pago pendiente o por verificar")
    @ApiResponse(responseCode = "409", description = "El pago ya no está pendiente ni por verificar", content = @Content(mediaType = PROBLEMA))
    @PostMapping("/{id}/cancelar")
    public PagoResponse cancelar(@PathVariable Long id, @AuthenticationPrincipal Jwt token) {
        return pagos.cancelar(id, usuario(token), esPersonal(token));
    }

    private static Long usuario(Jwt token) {
        return Long.valueOf(token.getSubject());
    }

    private static boolean esPersonal(Jwt token) {
        return !"CLIENTE".equals(token.getClaimAsString("rol"));
    }
}
