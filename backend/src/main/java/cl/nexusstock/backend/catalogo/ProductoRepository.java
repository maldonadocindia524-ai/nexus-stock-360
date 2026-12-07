package cl.nexusstock.backend.catalogo;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ProductoRepository extends JpaRepository<Producto, Long> {

    boolean existsBySkuIgnoreCase(String sku);

    boolean existsBySkuIgnoreCaseAndIdNot(String sku, Long id);

    /**
     * Búsqueda del catálogo. Los filtros nulos no se aplican. El texto se busca en el SKU
     * y en el nombre, sin distinguir mayúsculas ni tildes (extensión unaccent, migración V9).
     */
    @EntityGraph(attributePaths = {"categoria", "marca"})
    @Query("""
            select p from Producto p
            where (:texto is null
                   or lower(function('unaccent', p.nombre)) like lower(function('unaccent', concat('%', cast(:texto as string), '%')))
                   or lower(p.sku) like lower(concat('%', cast(:texto as string), '%')))
              and (:categoriaId is null or p.categoria.id = :categoriaId)
              and (:marcaId is null or p.marca.id = :marcaId)
              and (:incluirInactivos = true or p.activo = true)
            """)
    Page<Producto> buscar(String texto, Long categoriaId, Long marcaId, boolean incluirInactivos, Pageable pagina);
}
