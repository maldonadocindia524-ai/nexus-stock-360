package cl.nexusstock.backend.catalogo;

import java.net.URI;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import cl.nexusstock.backend.catalogo.CatalogoDtos.PaginaResponse;
import cl.nexusstock.backend.catalogo.CatalogoDtos.ProductoResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;

/**
 * Productos del catálogo (HU-02). El personal de la tienda consulta; solo administración
 * crea, edita, desactiva y reactiva. Los productos no se borran.
 */
@RestController
@RequestMapping("/api/productos")
@Tag(name = "Productos", description = "Catálogo (HU-02). Consulta: personal de la tienda. Escritura: solo ADMINISTRADOR.")
public class ProductoController {

    static final String PERSONAL = "hasAnyRole('ADMINISTRADOR', 'SUPERVISOR', 'VENDEDOR', 'BODEGUERO')";
    static final String ADMINISTRACION = "hasRole('ADMINISTRADOR')";

    private final CatalogoService catalogo;

    public ProductoController(CatalogoService catalogo) {
        this.catalogo = catalogo;
    }

    /**
     * Busca productos por texto (SKU o nombre), categoría y marca, ordenados por nombre.
     * {@code incluirInactivos} solo tiene efecto para administración.
     */
    @Operation(summary = "Buscar productos",
            description = "Filtra por texto (SKU o nombre, sin distinguir tildes ni mayúsculas), categoría y marca. "
                    + "Paginado: tamano máximo 100. incluirInactivos solo aplica a ADMINISTRADOR.")
    @GetMapping
    @PreAuthorize(PERSONAL)
    public PaginaResponse<ProductoResponse> buscar(
            @RequestParam(required = false) String texto,
            @RequestParam(required = false) Long categoriaId,
            @RequestParam(required = false) Long marcaId,
            @RequestParam(defaultValue = "false") boolean incluirInactivos,
            @RequestParam(defaultValue = "0") int pagina,
            @RequestParam(defaultValue = "20") int tamano,
            Authentication autenticacion) {
        return catalogo.buscar(texto, categoriaId, marcaId, incluirInactivos && esAdministracion(autenticacion),
                pagina, tamano);
    }

    @Operation(summary = "Obtener un producto")
    @ApiResponse(responseCode = "200", description = "Producto encontrado")
    @ApiResponse(responseCode = "404", description = "No existe (o está desactivado y quien consulta no es ADMINISTRADOR)", content = @Content(mediaType = "application/problem+json"))
    @GetMapping("/{id}")
    @PreAuthorize(PERSONAL)
    public ProductoResponse obtener(@PathVariable Long id, Authentication autenticacion) {
        return catalogo.obtener(id, esAdministracion(autenticacion));
    }

    @Operation(summary = "Crear producto", description = "El SKU se guarda en mayúsculas. Solo ADMINISTRADOR.")
    @ApiResponse(responseCode = "201", description = "Producto creado", content = @Content(schema = @Schema(implementation = ProductoResponse.class)))
    @ApiResponse(responseCode = "400", description = "Datos inválidos: el campo errores trae el mensaje de cada campo", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "409", description = "SKU repetido", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "422", description = "Categoría o marca inexistente", content = @Content(mediaType = "application/problem+json"))
    @PostMapping
    @PreAuthorize(ADMINISTRACION)
    public ResponseEntity<ProductoResponse> crear(@Valid @RequestBody ProductoRequest datos,
            @AuthenticationPrincipal Jwt token) {
        ProductoResponse creado = catalogo.crear(datos, usuarioId(token));
        return ResponseEntity.created(URI.create("/api/productos/" + creado.id())).body(creado);
    }

    @Operation(summary = "Editar producto", description = "No permite cambiar si el producto se controla por número de serie. Solo ADMINISTRADOR.")
    @PutMapping("/{id}")
    @PreAuthorize(ADMINISTRACION)
    public ProductoResponse editar(@PathVariable Long id, @Valid @RequestBody ProductoRequest datos,
            @AuthenticationPrincipal Jwt token) {
        return catalogo.editar(id, datos, usuarioId(token));
    }

    @Operation(summary = "Desactivar producto", description = "Los productos no se borran. Idempotente. Solo ADMINISTRADOR.")
    @PostMapping("/{id}/desactivar")
    @PreAuthorize(ADMINISTRACION)
    public ProductoResponse desactivar(@PathVariable Long id, @AuthenticationPrincipal Jwt token) {
        return catalogo.cambiarActivo(id, false, usuarioId(token));
    }

    @Operation(summary = "Reactivar producto", description = "Idempotente. Solo ADMINISTRADOR.")
    @PostMapping("/{id}/activar")
    @PreAuthorize(ADMINISTRACION)
    public ProductoResponse activar(@PathVariable Long id, @AuthenticationPrincipal Jwt token) {
        return catalogo.cambiarActivo(id, true, usuarioId(token));
    }

    static Long usuarioId(Jwt token) {
        return Long.valueOf(token.getSubject());
    }

    private static boolean esAdministracion(Authentication autenticacion) {
        return autenticacion.getAuthorities().stream()
                .anyMatch(autoridad -> "ROLE_ADMINISTRADOR".equals(autoridad.getAuthority()));
    }
}
