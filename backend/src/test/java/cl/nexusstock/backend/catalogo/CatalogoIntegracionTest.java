package cl.nexusstock.backend.catalogo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import com.jayway.jsonpath.JsonPath;

import cl.nexusstock.backend.TestcontainersConfiguration;

/**
 * Criterios de aceptación de HU-02 (catálogo: productos, categorías y marcas) contra un PostgreSQL real.
 * Parte de los 12 productos de los datos de prueba. Cada prueba se revierte al terminar.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class CatalogoIntegracionTest {

    private static final String CONTRASENA_DEMO = "Nexus2026!";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Nested
    class CrearProducto {

        @Test
        void administracion_crea_un_producto_activo_con_sku_en_mayusculas() throws Exception {
            crear(productoJson("gui-fen-tele", "Guitarra Fender Telecaster", "Guitarras", "Fender", "1150000", true))
                    .andExpect(status().isCreated())
                    .andExpect(header().string(HttpHeaders.LOCATION, startsWith("/api/productos/")))
                    .andExpect(jsonPath("$.sku").value("GUI-FEN-TELE"))
                    .andExpect(jsonPath("$.categoria.nombre").value("Guitarras"))
                    .andExpect(jsonPath("$.marca.nombre").value("Fender"))
                    .andExpect(jsonPath("$.precio").value(1150000))
                    .andExpect(jsonPath("$.serializado").value(true))
                    .andExpect(jsonPath("$.activo").value(true));

            assertThat(contarAuditoria("PRODUCTO_CREADO")).isEqualTo(1);
        }

        @Test
        void un_sku_repetido_responde_409_sin_distinguir_mayusculas() throws Exception {
            crear(productoJson("gui-fen-strat", "Otra Stratocaster", "Guitarras", "Fender", "100", false))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("Ya existe un producto con el SKU GUI-FEN-STRAT."));
        }

        @Test
        void datos_invalidos_responden_400_con_el_error_de_cada_campo() throws Exception {
            crear(productoJson("x", "", "Guitarras", "Fender", "-5", false))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.errores.sku").exists())
                    .andExpect(jsonPath("$.errores.nombre").exists())
                    .andExpect(jsonPath("$.errores.precio").value("El precio no puede ser negativo."));
        }

        @Test
        void una_categoria_inexistente_responde_422() throws Exception {
            String json = """
                    {"sku":"NUEVO-1","nombre":"Producto nuevo","categoriaId":999999,"marcaId":%d,"precio":1000}
                    """.formatted(idMarca("Fender"));
            crear(json).andExpect(status().isUnprocessableContent());
        }
    }

    @Nested
    class Permisos {

        @Test
        void sin_sesion_responde_401() throws Exception {
            mvc.perform(get("/api/productos")).andExpect(status().isUnauthorized());
        }

        @Test
        void un_vendedor_consulta_pero_no_puede_crear() throws Exception {
            mvc.perform(get("/api/productos").header(HttpHeaders.AUTHORIZATION, bearer("vendedor@nexusstock.test")))
                    .andExpect(status().isOk());
            mvc.perform(post("/api/productos").header(HttpHeaders.AUTHORIZATION, bearer("vendedor@nexusstock.test"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(productoJson("NUEVO-2", "Producto nuevo", "Guitarras", "Fender", "1000", false)))
                    .andExpect(status().isForbidden());
        }

        @Test
        void el_permiso_se_revisa_antes_que_los_datos() throws Exception {
            mvc.perform(post("/api/productos").header(HttpHeaders.AUTHORIZATION, bearer("vendedor@nexusstock.test"))
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden());
            mvc.perform(put("/api/productos/1").header(HttpHeaders.AUTHORIZATION, bearer("bodega@nexusstock.test"))
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden());
        }

        @Test
        void un_cliente_no_usa_esta_api_porque_tendra_la_tienda_web() throws Exception {
            mvc.perform(get("/api/productos").header(HttpHeaders.AUTHORIZATION, bearer("cliente@nexusstock.test")))
                    .andExpect(status().isForbidden());
        }

        @Test
        void solo_administracion_crea_categorias_y_marcas() throws Exception {
            mvc.perform(post("/api/marcas").header(HttpHeaders.AUTHORIZATION, bearer("bodega@nexusstock.test"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"nombre\":\"Taylor\"}"))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    class Buscar {

        @Test
        void sin_filtros_entrega_paginas_ordenadas_por_nombre() throws Exception {
            mvc.perform(get("/api/productos").param("tamano", "5").header(HttpHeaders.AUTHORIZATION, admin()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.contenido.length()").value(5))
                    .andExpect(jsonPath("$.totalElementos").value(12))
                    .andExpect(jsonPath("$.totalPaginas").value(3))
                    .andExpect(jsonPath("$.contenido[0].nombre").value("Amplificador Marshall MG30GFX"));
        }

        @Test
        void busca_sin_distinguir_tildes_ni_mayusculas() throws Exception {
            mvc.perform(get("/api/productos").param("texto", "BATERIA").header(HttpHeaders.AUTHORIZATION, admin()))
                    .andExpect(jsonPath("$.totalElementos").value(1))
                    .andExpect(jsonPath("$.contenido[0].sku").value("BAT-PEA-ROADSHOW"));
        }

        @Test
        void busca_por_parte_del_sku() throws Exception {
            mvc.perform(get("/api/productos").param("texto", "acc-").header(HttpHeaders.AUTHORIZATION, admin()))
                    .andExpect(jsonPath("$.totalElementos").value(4));
        }

        @Test
        void filtra_por_categoria_y_marca() throws Exception {
            mvc.perform(get("/api/productos").header(HttpHeaders.AUTHORIZATION, admin())
                            .param("categoriaId", idCategoria("Teclados").toString())
                            .param("marcaId", idMarca("Yamaha").toString()))
                    .andExpect(jsonPath("$.totalElementos").value(1))
                    .andExpect(jsonPath("$.contenido[0].sku").value("TEC-YAM-PSR"));
        }

        @Test
        void limita_el_tamano_de_pagina_a_100() throws Exception {
            mvc.perform(get("/api/productos").param("tamano", "5000").header(HttpHeaders.AUTHORIZATION, admin()))
                    .andExpect(jsonPath("$.tamano").value(100));
        }
    }

    @Nested
    class Editar {

        @Test
        void edita_nombre_y_precio_y_audita_solo_lo_que_cambio() throws Exception {
            Long id = idProducto("GUI-YAM-C40");

            editar(id, productoJson("GUI-YAM-C40", "Guitarra clásica Yamaha C40 II", "Guitarras", "Yamaha", "139990", null))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.nombre").value("Guitarra clásica Yamaha C40 II"))
                    .andExpect(jsonPath("$.precio").value(139990));

            String detalle = jdbc.queryForObject(
                    "select detalle::text from auditoria where accion = 'PRODUCTO_EDITADO' and entidad_id = ?",
                    String.class, id.toString());
            assertThat(detalle).contains("precio", "129990.00 → 139990", "nombre").doesNotContain("\"sku\"", "marca");
        }

        @Test
        void no_permite_cambiar_si_es_serializado() throws Exception {
            editar(idProducto("GUI-YAM-C40"),
                    productoJson("GUI-YAM-C40", "Guitarra clásica Yamaha C40", "Guitarras", "Yamaha", "129990", true))
                    .andExpect(status().isUnprocessableContent());
        }

        @Test
        void no_permite_usar_el_sku_de_otro_producto() throws Exception {
            editar(idProducto("GUI-YAM-C40"),
                    productoJson("GUI-GIB-LP", "Guitarra clásica Yamaha C40", "Guitarras", "Yamaha", "129990", null))
                    .andExpect(status().isConflict());
        }

        @Test
        void un_producto_inexistente_responde_404() throws Exception {
            editar(999999L, productoJson("NUEVO-3", "Producto", "Guitarras", "Yamaha", "1", null))
                    .andExpect(status().isNotFound());
        }
    }

    @Nested
    class DesactivarYActivar {

        @Test
        void un_producto_desactivado_desaparece_para_el_personal_pero_no_para_administracion() throws Exception {
            Long id = idProducto("AMP-MAR-MG30");
            String vendedor = bearer("vendedor@nexusstock.test");

            mvc.perform(post("/api/productos/{id}/desactivar", id).header(HttpHeaders.AUTHORIZATION, admin()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.activo").value(false));

            mvc.perform(get("/api/productos").param("tamano", "100").header(HttpHeaders.AUTHORIZATION, vendedor))
                    .andExpect(jsonPath("$.totalElementos").value(11))
                    .andExpect(jsonPath("$.contenido[*].sku", not(hasItem("AMP-MAR-MG30"))));
            mvc.perform(get("/api/productos/{id}", id).header(HttpHeaders.AUTHORIZATION, vendedor))
                    .andExpect(status().isNotFound());
            mvc.perform(get("/api/productos").param("incluirInactivos", "true").header(HttpHeaders.AUTHORIZATION, vendedor))
                    .andExpect(jsonPath("$.totalElementos").value(11));

            mvc.perform(get("/api/productos").param("incluirInactivos", "true").header(HttpHeaders.AUTHORIZATION, admin()))
                    .andExpect(jsonPath("$.totalElementos").value(12));
        }

        @Test
        void desactivar_dos_veces_se_audita_una_sola_vez_y_se_puede_reactivar() throws Exception {
            Long id = idProducto("AMP-MAR-MG30");
            String admin = admin();

            mvc.perform(post("/api/productos/{id}/desactivar", id).header(HttpHeaders.AUTHORIZATION, admin));
            mvc.perform(post("/api/productos/{id}/desactivar", id).header(HttpHeaders.AUTHORIZATION, admin));
            mvc.perform(post("/api/productos/{id}/activar", id).header(HttpHeaders.AUTHORIZATION, admin))
                    .andExpect(jsonPath("$.activo").value(true));

            assertThat(contarAuditoria("PRODUCTO_DESACTIVADO")).isEqualTo(1);
            assertThat(contarAuditoria("PRODUCTO_ACTIVADO")).isEqualTo(1);
        }
    }

    @Nested
    class CategoriasYMarcas {

        @Test
        void lista_categorias_y_marcas_ordenadas() throws Exception {
            mvc.perform(get("/api/categorias").header(HttpHeaders.AUTHORIZATION, admin()))
                    .andExpect(jsonPath("$.length()").value(6))
                    .andExpect(jsonPath("$[0].nombre").value("Accesorios"));
            mvc.perform(get("/api/marcas").header(HttpHeaders.AUTHORIZATION, admin()))
                    .andExpect(jsonPath("$.length()").value(11))
                    .andExpect(jsonPath("$[*].nombre", everyItem(not(startsWith(" ")))));
        }

        @Test
        void crea_una_marca_nueva_y_la_usa_en_un_producto() throws Exception {
            String respuesta = mvc.perform(post("/api/marcas").header(HttpHeaders.AUTHORIZATION, admin())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"nombre\":\"  Taylor \"}"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.nombre").value("Taylor"))
                    .andReturn().getResponse().getContentAsString();
            Integer marcaId = JsonPath.read(respuesta, "$.id");

            crear("""
                    {"sku":"GUI-TAY-114","nombre":"Guitarra acústica Taylor 114ce","categoriaId":%d,"marcaId":%d,"precio":1490000}
                    """.formatted(idCategoria("Guitarras"), marcaId))
                    .andExpect(status().isCreated());
            assertThat(contarAuditoria("MARCA_CREADA")).isEqualTo(1);
        }

        @Test
        void una_categoria_repetida_responde_409_sin_distinguir_mayusculas() throws Exception {
            mvc.perform(post("/api/categorias").header(HttpHeaders.AUTHORIZATION, admin())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"nombre\":\"guitarras\"}"))
                    .andExpect(status().isConflict());
        }
    }

    // --- utilidades -----------------------------------------------------------------------------

    private ResultActions crear(String json) throws Exception {
        return mvc.perform(post("/api/productos").header(HttpHeaders.AUTHORIZATION, admin())
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions editar(Long id, String json) throws Exception {
        return mvc.perform(put("/api/productos/{id}", id).header(HttpHeaders.AUTHORIZATION, admin())
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String productoJson(String sku, String nombre, String categoria, String marca, String precio,
            Boolean serializado) {
        return """
                {"sku":"%s","nombre":"%s","categoriaId":%d,"marcaId":%d,"precio":%s,"serializado":%s}
                """.formatted(sku, nombre, idCategoria(categoria), idMarca(marca), precio, serializado);
    }

    private String admin() throws Exception {
        return bearer("admin@nexusstock.test");
    }

    private String bearer(String email) throws Exception {
        String cuerpo = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"contrasena\":\"%s\"}".formatted(email, CONTRASENA_DEMO)))
                .andReturn().getResponse().getContentAsString();
        return "Bearer " + JsonPath.read(cuerpo, "$.tokenAcceso");
    }

    private Long idCategoria(String nombre) {
        return jdbc.queryForObject("select categoria_id from categoria where nombre = ?", Long.class, nombre);
    }

    private Long idMarca(String nombre) {
        return jdbc.queryForObject("select marca_id from marca where nombre = ?", Long.class, nombre);
    }

    private Long idProducto(String sku) {
        return jdbc.queryForObject("select producto_id from producto where sku = ?", Long.class, sku);
    }

    private long contarAuditoria(String accion) {
        return jdbc.queryForObject("select count(*) from auditoria where accion = ?", Long.class, accion);
    }
}
