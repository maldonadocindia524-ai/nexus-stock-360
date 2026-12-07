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
import jakarta.validation.Valid;

/**
 * Productos del catálogo (HU-02). El personal de la tienda consulta; solo administración
 * crea, edita, desactiva y reactiva. Los productos no se borran.
 */
@RestController
@RequestMapping("/api/productos")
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

    @GetMapping("/{id}")
    @PreAuthorize(PERSONAL)
    public ProductoResponse obtener(@PathVariable Long id, Authentication autenticacion) {
        return catalogo.obtener(id, esAdministracion(autenticacion));
    }

    @PostMapping
    @PreAuthorize(ADMINISTRACION)
    public ResponseEntity<ProductoResponse> crear(@Valid @RequestBody ProductoRequest datos,
            @AuthenticationPrincipal Jwt token) {
        ProductoResponse creado = catalogo.crear(datos, usuarioId(token));
        return ResponseEntity.created(URI.create("/api/productos/" + creado.id())).body(creado);
    }

    @PutMapping("/{id}")
    @PreAuthorize(ADMINISTRACION)
    public ProductoResponse editar(@PathVariable Long id, @Valid @RequestBody ProductoRequest datos,
            @AuthenticationPrincipal Jwt token) {
        return catalogo.editar(id, datos, usuarioId(token));
    }

    @PostMapping("/{id}/desactivar")
    @PreAuthorize(ADMINISTRACION)
    public ProductoResponse desactivar(@PathVariable Long id, @AuthenticationPrincipal Jwt token) {
        return catalogo.cambiarActivo(id, false, usuarioId(token));
    }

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
