package cl.nexusstock.backend.catalogo;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Function;

import org.springframework.data.domain.Page;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Datos que entran y salen de la API del catálogo (records; nunca se expone la entidad). */
public final class CatalogoDtos {

    private CatalogoDtos() {
    }

    /** Categoría o marca: solo identificador y nombre. */
    public record OpcionResponse(Long id, String nombre) {
        static OpcionResponse desde(Categoria categoria) {
            return new OpcionResponse(categoria.getId(), categoria.getNombre());
        }

        static OpcionResponse desde(Marca marca) {
            return new OpcionResponse(marca.getId(), marca.getNombre());
        }
    }

    /** Cuerpo para crear una categoría o una marca. */
    public record NombreRequest(
            @NotBlank(message = "El nombre es obligatorio.")
            @Size(min = 2, max = 80, message = "El nombre debe tener entre 2 y 80 caracteres.")
            String nombre) {
    }

    public record ProductoResponse(Long id, String sku, String nombre, OpcionResponse categoria, OpcionResponse marca,
            BigDecimal precio, boolean serializado, boolean activo) {
        static ProductoResponse desde(Producto producto) {
            return new ProductoResponse(producto.getId(), producto.getSku(), producto.getNombre(),
                    OpcionResponse.desde(producto.getCategoria()), OpcionResponse.desde(producto.getMarca()),
                    producto.getPrecio(), producto.isSerializado(), producto.isActivo());
        }
    }

    /**
     * Una página de resultados.
     *
     * @param contenido      elementos de esta página
     * @param pagina         número de página, desde 0
     * @param tamano         elementos por página
     * @param totalElementos total de resultados
     * @param totalPaginas   total de páginas
     */
    public record PaginaResponse<T>(List<T> contenido, int pagina, int tamano, long totalElementos, int totalPaginas) {
        static <E, T> PaginaResponse<T> desde(Page<E> pagina, Function<E, T> convertir) {
            return new PaginaResponse<>(pagina.getContent().stream().map(convertir).toList(), pagina.getNumber(),
                    pagina.getSize(), pagina.getTotalElements(), pagina.getTotalPages());
        }
    }
}
