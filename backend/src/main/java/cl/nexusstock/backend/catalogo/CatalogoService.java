package cl.nexusstock.backend.catalogo;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cl.nexusstock.backend.auditoria.AuditoriaService;
import cl.nexusstock.backend.catalogo.CatalogoDtos.OpcionResponse;
import cl.nexusstock.backend.catalogo.CatalogoDtos.PaginaResponse;
import cl.nexusstock.backend.catalogo.CatalogoDtos.ProductoResponse;
import cl.nexusstock.backend.comun.ErrorNegocio;

/** Reglas del catálogo: productos, categorías y marcas (HU-02, RF-02 y RF-03). */
@Service
public class CatalogoService {

    static final int TAMANO_MAXIMO_PAGINA = 100;
    private static final String ENTIDAD_PRODUCTO = "producto";

    private final ProductoRepository productos;
    private final CategoriaRepository categorias;
    private final MarcaRepository marcas;
    private final AuditoriaService auditoria;
    private final Clock reloj;

    public CatalogoService(ProductoRepository productos, CategoriaRepository categorias, MarcaRepository marcas,
            AuditoriaService auditoria, Clock reloj) {
        this.productos = productos;
        this.categorias = categorias;
        this.marcas = marcas;
        this.auditoria = auditoria;
        this.reloj = reloj;
    }

    @Transactional(readOnly = true)
    public PaginaResponse<ProductoResponse> buscar(String texto, Long categoriaId, Long marcaId,
            boolean incluirInactivos, int pagina, int tamano) {
        String filtro = texto == null || texto.isBlank() ? null : texto.trim();
        PageRequest solicitud = PageRequest.of(Math.max(pagina, 0), Math.clamp(tamano, 1, TAMANO_MAXIMO_PAGINA),
                Sort.by("nombre").and(Sort.by("id")));
        return PaginaResponse.desde(productos.buscar(filtro, categoriaId, marcaId, incluirInactivos, solicitud),
                ProductoResponse::desde);
    }

    /** Un producto desactivado solo lo ve quien puede administrar el catálogo. */
    @Transactional(readOnly = true)
    public ProductoResponse obtener(Long id, boolean incluirInactivos) {
        Producto producto = productos.findById(id)
                .filter(encontrado -> incluirInactivos || encontrado.isActivo())
                .orElseThrow(() -> ErrorNegocio.noEncontrado("un producto", id));
        return ProductoResponse.desde(producto);
    }

    @Transactional
    public ProductoResponse crear(ProductoRequest datos, Long usuarioId) {
        String sku = normalizarSku(datos.sku());
        if (productos.existsBySkuIgnoreCase(sku)) {
            throw skuRepetido(sku);
        }
        Producto producto = productos.save(new Producto(sku, datos.nombre().trim(), categoria(datos.categoriaId()),
                marca(datos.marcaId()), datos.precio(), Boolean.TRUE.equals(datos.serializado()), reloj.instant()));
        auditoria.registrar(usuarioId, "PRODUCTO_CREADO", ENTIDAD_PRODUCTO, producto.getId().toString(),
                Map.of("sku", sku, "precio", producto.getPrecio().toPlainString()));
        return ProductoResponse.desde(producto);
    }

    @Transactional
    public ProductoResponse editar(Long id, ProductoRequest datos, Long usuarioId) {
        Producto producto = productos.findById(id).orElseThrow(() -> ErrorNegocio.noEncontrado("un producto", id));
        if (datos.serializado() != null && datos.serializado() != producto.isSerializado()) {
            throw ErrorNegocio.datoInvalido("serializado-no-editable",
                    "No se puede cambiar si un producto se controla por número de serie: sus unidades dependen de ello.");
        }
        String sku = normalizarSku(datos.sku());
        if (productos.existsBySkuIgnoreCaseAndIdNot(sku, id)) {
            throw skuRepetido(sku);
        }
        Categoria categoria = categoria(datos.categoriaId());
        Marca marca = marca(datos.marcaId());

        // La auditoría guarda solo los campos que cambiaron, con su valor anterior y el nuevo.
        Map<String, String> cambios = new LinkedHashMap<>();
        anotarCambio(cambios, "sku", producto.getSku(), sku);
        anotarCambio(cambios, "nombre", producto.getNombre(), datos.nombre().trim());
        anotarCambio(cambios, "categoria", producto.getCategoria().getNombre(), categoria.getNombre());
        anotarCambio(cambios, "marca", producto.getMarca().getNombre(), marca.getNombre());
        if (producto.getPrecio().compareTo(datos.precio()) != 0) {
            cambios.put("precio", producto.getPrecio().toPlainString() + " → " + datos.precio().toPlainString());
        }

        producto.editar(sku, datos.nombre().trim(), categoria, marca, datos.precio());
        if (!cambios.isEmpty()) {
            auditoria.registrar(usuarioId, "PRODUCTO_EDITADO", ENTIDAD_PRODUCTO, id.toString(), cambios);
        }
        return ProductoResponse.desde(producto);
    }

    /** Activar o desactivar es idempotente: repetir la misma acción no cambia nada ni se audita dos veces. */
    @Transactional
    public ProductoResponse cambiarActivo(Long id, boolean activo, Long usuarioId) {
        Producto producto = productos.findById(id).orElseThrow(() -> ErrorNegocio.noEncontrado("un producto", id));
        if (producto.isActivo() != activo) {
            producto.cambiarActivo(activo);
            auditoria.registrar(usuarioId, activo ? "PRODUCTO_ACTIVADO" : "PRODUCTO_DESACTIVADO", ENTIDAD_PRODUCTO,
                    id.toString(), Map.of("sku", producto.getSku()));
        }
        return ProductoResponse.desde(producto);
    }

    @Transactional(readOnly = true)
    public List<OpcionResponse> categorias() {
        return categorias.findAllByOrderByNombreAsc().stream().map(OpcionResponse::desde).toList();
    }

    @Transactional(readOnly = true)
    public List<OpcionResponse> marcas() {
        return marcas.findAllByOrderByNombreAsc().stream().map(OpcionResponse::desde).toList();
    }

    @Transactional
    public OpcionResponse crearCategoria(String nombre, Long usuarioId) {
        String limpio = nombre.trim();
        if (categorias.existsByNombreIgnoreCase(limpio)) {
            throw ErrorNegocio.conflicto("categoria-repetida", "Ya existe la categoría «" + limpio + "».");
        }
        Categoria categoria = categorias.save(new Categoria(limpio));
        auditoria.registrar(usuarioId, "CATEGORIA_CREADA", "categoria", categoria.getId().toString(),
                Map.of("nombre", limpio));
        return OpcionResponse.desde(categoria);
    }

    @Transactional
    public OpcionResponse crearMarca(String nombre, Long usuarioId) {
        String limpio = nombre.trim();
        if (marcas.existsByNombreIgnoreCase(limpio)) {
            throw ErrorNegocio.conflicto("marca-repetida", "Ya existe la marca «" + limpio + "».");
        }
        Marca marca = marcas.save(new Marca(limpio));
        auditoria.registrar(usuarioId, "MARCA_CREADA", "marca", marca.getId().toString(), Map.of("nombre", limpio));
        return OpcionResponse.desde(marca);
    }

    private Categoria categoria(Long id) {
        return categorias.findById(id).orElseThrow(() -> ErrorNegocio.datoInvalido("categoria-inexistente",
                "La categoría " + id + " no existe."));
    }

    private Marca marca(Long id) {
        return marcas.findById(id).orElseThrow(() -> ErrorNegocio.datoInvalido("marca-inexistente",
                "La marca " + id + " no existe."));
    }

    private static String normalizarSku(String sku) {
        return sku.trim().toUpperCase(Locale.ROOT);
    }

    private static ErrorNegocio skuRepetido(String sku) {
        return ErrorNegocio.conflicto("sku-repetido", "Ya existe un producto con el SKU " + sku + ".");
    }

    private static void anotarCambio(Map<String, String> cambios, String campo, String antes, String despues) {
        if (!Objects.equals(antes, despues)) {
            cambios.put(campo, antes + " → " + despues);
        }
    }
}
