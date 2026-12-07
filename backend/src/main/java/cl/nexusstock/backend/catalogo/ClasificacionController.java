package cl.nexusstock.backend.catalogo;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.net.URI;
import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import cl.nexusstock.backend.catalogo.CatalogoDtos.NombreRequest;
import cl.nexusstock.backend.catalogo.CatalogoDtos.OpcionResponse;
import jakarta.validation.Valid;

/** Categorías y marcas para clasificar los productos (RF-03). */
@RestController
@Tag(name = "Categorías y marcas", description = "Clasificación del catálogo (HU-02).")
public class ClasificacionController {

    private final CatalogoService catalogo;

    public ClasificacionController(CatalogoService catalogo) {
        this.catalogo = catalogo;
    }

    @Operation(summary = "Listar categorías")
    @GetMapping("/api/categorias")
    @PreAuthorize(ProductoController.PERSONAL)
    public List<OpcionResponse> categorias() {
        return catalogo.categorias();
    }

    @Operation(summary = "Crear categoría", description = "Solo ADMINISTRADOR. 409 si el nombre ya existe.")
    @ApiResponse(responseCode = "201", description = "Creada", content = @Content(schema = @Schema(implementation = OpcionResponse.class)))
    @ApiResponse(responseCode = "409", description = "El nombre ya existe", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/api/categorias")
    @PreAuthorize(ProductoController.ADMINISTRACION)
    public ResponseEntity<OpcionResponse> crearCategoria(@Valid @RequestBody NombreRequest datos,
            @AuthenticationPrincipal Jwt token) {
        OpcionResponse creada = catalogo.crearCategoria(datos.nombre(), ProductoController.usuarioId(token));
        return ResponseEntity.created(URI.create("/api/categorias/" + creada.id())).body(creada);
    }

    @Operation(summary = "Listar marcas")
    @GetMapping("/api/marcas")
    @PreAuthorize(ProductoController.PERSONAL)
    public List<OpcionResponse> marcas() {
        return catalogo.marcas();
    }

    @Operation(summary = "Crear marca", description = "Solo ADMINISTRADOR. 409 si el nombre ya existe.")
    @ApiResponse(responseCode = "201", description = "Creada", content = @Content(schema = @Schema(implementation = OpcionResponse.class)))
    @ApiResponse(responseCode = "409", description = "El nombre ya existe", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/api/marcas")
    @PreAuthorize(ProductoController.ADMINISTRACION)
    public ResponseEntity<OpcionResponse> crearMarca(@Valid @RequestBody NombreRequest datos,
            @AuthenticationPrincipal Jwt token) {
        OpcionResponse creada = catalogo.crearMarca(datos.nombre(), ProductoController.usuarioId(token));
        return ResponseEntity.created(URI.create("/api/marcas/" + creada.id())).body(creada);
    }
}
