package cl.nexusstock.backend.inventario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
 * Criterios de aceptación de HU-04 (transferencias de bodega a tienda) contra un PostgreSQL real.
 * Cada prueba se revierte al terminar.
 *
 * <p>Saldos usados: Guitarra clásica Yamaha C40 (10 en bodega, 6 en tienda) y Fender Stratocaster
 * serializada (MX24001003 en bodega; MX24001001 y MX24001002 en tienda).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class TransferenciaIntegracionTest {

    private static final String CONTRASENA_DEMO = "Nexus2026!";
    private static final String C40 = "GUI-YAM-C40";
    private static final String STRAT = "GUI-FEN-STRAT";
    private static final String TIENDA = "Tienda Central";
    private static final String BODEGA = "Bodega Central";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Nested
    class Crear {

        @Test
        void bodega_prepara_una_transferencia_sin_mover_todavia_el_stock() throws Exception {
            crear(bodega(), reposicionJson(4))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.codigo", startsWith("TRF-")))
                    .andExpect(jsonPath("$.estado").value("PREPARADA"))
                    .andExpect(jsonPath("$.origen.nombre").value(BODEGA))
                    .andExpect(jsonPath("$.destino.nombre").value(TIENDA))
                    .andExpect(jsonPath("$.creadaPor").value("Bodega Demo"))
                    .andExpect(jsonPath("$.unidades").value(5))
                    .andExpect(jsonPath("$.lineas", hasSize(2)));

            assertThat(fisica(C40, BODEGA)).isEqualTo(10);
            assertThat(estadoUnidad("MX24001003")).isEqualTo("DISPONIBLE");
            assertThat(contarAuditoria("TRANSFERENCIA_CREADA")).isEqualTo(1);
        }

        @Test
        void el_origen_y_el_destino_deben_ser_distintos() throws Exception {
            crear(bodega(), """
                    {"origenId":%d,"destinoId":%d,"lineas":[{"productoId":%d,"cantidad":1}]}
                    """.formatted(idUbicacion(BODEGA), idUbicacion(BODEGA), idProducto(C40)))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.detail").value("El origen y el destino deben ser distintos."));
        }

        @Test
        void no_se_prepara_si_el_origen_no_tiene_stock_suficiente() throws Exception {
            crear(bodega(), lineaC40(11))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value(
                            "Stock disponible insuficiente de GUI-YAM-C40 en Bodega Central: hay 10 y se pidieron 11."));
        }

        @Test
        void una_unidad_que_no_esta_en_el_origen_no_se_puede_transferir() throws Exception {
            crear(bodega(), """
                    {"origenId":%d,"destinoId":%d,"lineas":[{"productoId":%d,"numerosSerie":["MX24001001"]}]}
                    """.formatted(idUbicacion(BODEGA), idUbicacion(TIENDA), idProducto(STRAT)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("Estas unidades no están disponibles en Bodega Central: MX24001001."));
        }

        @Test
        void un_producto_va_en_una_sola_linea() throws Exception {
            crear(bodega(), """
                    {"origenId":%d,"destinoId":%d,"lineas":[{"productoId":%d,"cantidad":1},{"productoId":%3$d,"cantidad":2}]}
                    """.formatted(idUbicacion(BODEGA), idUbicacion(TIENDA), idProducto(C40)))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.endsWith("producto-repetido")));
        }

        @Test
        void sin_productos_responde_400_y_el_vendedor_no_puede_crear() throws Exception {
            crear(bodega(), """
                    {"origenId":%d,"destinoId":%d,"lineas":[]}
                    """.formatted(idUbicacion(BODEGA), idUbicacion(TIENDA)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errores.lineas").value("Agrega al menos un producto."));
            crear(vendedor(), "{}").andExpect(status().isForbidden());
        }
    }

    @Nested
    class Enviar {

        @Test
        void al_enviar_el_stock_sale_del_origen_y_queda_en_transito_hacia_el_destino() throws Exception {
            Long id = preparar(4);

            accion(bodega(), id, "enviar")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.estado").value("ENVIADA"));

            assertThat(fisica(C40, BODEGA)).isEqualTo(6);
            assertThat(fisica(STRAT, BODEGA)).isZero();
            assertThat(estadoUnidad("MX24001003")).isEqualTo("EN_TRANSITO");
            assertThat(jdbc.queryForObject("""
                    select count(*) from movimiento_inventario where tipo = 'TRANSFERENCIA_SALIDA' and referencia = ?
                    """, Integer.class, TransferenciaService.codigo(id))).isEqualTo(2);
            mvc.perform(get("/api/inventario").header(HttpHeaders.AUTHORIZATION, vendedor())
                            .param("texto", C40).param("ubicacionId", idUbicacion(TIENDA).toString()))
                    .andExpect(jsonPath("$.contenido[0].fisica").value(6))
                    .andExpect(jsonPath("$.contenido[0].enTransito").value(4));
        }

        @Test
        void no_se_envia_dos_veces() throws Exception {
            Long id = preparar(1);
            accion(bodega(), id, "enviar").andExpect(status().isOk());

            accion(bodega(), id, "enviar")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("La transferencia " + TransferenciaService.codigo(id)
                            + " está enviada: solo se puede enviar una transferencia preparada."));
            assertThat(fisica(C40, BODEGA)).isEqualTo(9);
        }

        @Test
        void si_el_stock_bajo_despues_de_prepararla_no_se_envia_nada() throws Exception {
            Long id = preparar(10);
            jdbc.update("update inventario set cantidad_fisica = 9 where producto_id = ? and ubicacion_id = ?",
                    idProducto(C40), idUbicacion(BODEGA));

            accion(bodega(), id, "enviar")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value(
                            "Stock disponible insuficiente de GUI-YAM-C40 en Bodega Central: hay 9 y se pidieron 10."));
        }
    }

    @Nested
    class Recibir {

        @Test
        void la_tienda_confirma_la_llegada_y_el_stock_entra_al_destino() throws Exception {
            Long id = preparar(4);
            accion(bodega(), id, "enviar").andExpect(status().isOk());

            accion(vendedor(), id, "recibir")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.estado").value("RECIBIDA"))
                    .andExpect(jsonPath("$.recibidaEn", notNullValue()));

            assertThat(fisica(C40, TIENDA)).isEqualTo(10);
            assertThat(fisica(STRAT, TIENDA)).isEqualTo(3);
            assertThat(jdbc.queryForObject("""
                    select u.nombre || '|' || s.estado from unidad_serializada s join ubicacion u on u.ubicacion_id = s.ubicacion_id
                     where s.numero_serie = 'MX24001003'
                    """, String.class)).isEqualTo("Tienda Central|DISPONIBLE");
            assertThat(jdbc.queryForObject("""
                    select string_agg(distinct us.email, ',') from movimiento_inventario m join usuario us on us.usuario_id = m.usuario_id
                     where m.tipo = 'TRANSFERENCIA_ENTRADA' and m.referencia = ?
                    """, String.class, TransferenciaService.codigo(id))).isEqualTo("vendedor@nexusstock.test");
            assertThat(contarAuditoria("TRANSFERENCIA_RECIBIDA")).isEqualTo(1);
        }

        @Test
        void no_se_recibe_dos_veces_ni_una_que_no_fue_enviada() throws Exception {
            Long preparada = preparar(1);
            accion(vendedor(), preparada, "recibir")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("La transferencia " + TransferenciaService.codigo(preparada)
                            + " está preparada: solo se puede recibir una transferencia enviada."));

            accion(bodega(), preparada, "enviar").andExpect(status().isOk());
            accion(vendedor(), preparada, "recibir").andExpect(status().isOk());
            accion(vendedor(), preparada, "recibir").andExpect(status().isConflict());
            assertThat(fisica(C40, TIENDA)).isEqualTo(7);
        }
    }

    @Nested
    class Anular {

        @Test
        void una_preparada_se_anula_pero_una_enviada_no() throws Exception {
            Long preparada = preparar(1);
            accion(bodega(), preparada, "anular")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.estado").value("ANULADA"));

            Long enviada = preparar(1);
            accion(bodega(), enviada, "enviar").andExpect(status().isOk());
            accion(bodega(), enviada, "anular").andExpect(status().isConflict());
        }

        @Test
        void el_vendedor_no_envia_ni_anula() throws Exception {
            Long id = preparar(1);
            accion(vendedor(), id, "enviar").andExpect(status().isForbidden());
            accion(vendedor(), id, "anular").andExpect(status().isForbidden());
        }
    }

    @Nested
    class Consulta {

        @Test
        void lista_por_estado_y_responde_404_si_no_existe() throws Exception {
            Long enviada = preparar(1);
            accion(bodega(), enviada, "enviar").andExpect(status().isOk());
            preparar(1);

            mvc.perform(get("/api/transferencias").header(HttpHeaders.AUTHORIZATION, vendedor()).param("estado", "ENVIADA"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElementos").value(1))
                    .andExpect(jsonPath("$.contenido[*].estado", everyItem(is("ENVIADA"))))
                    .andExpect(jsonPath("$.contenido[0].lineas[1].numerosSerie[0]").value("MX24001003"));
            mvc.perform(get("/api/transferencias/999999").header(HttpHeaders.AUTHORIZATION, vendedor()))
                    .andExpect(status().isNotFound());
        }
    }

    // --- Ayudas -----------------------------------------------------------------------------------

    /** Reposición de bodega a tienda: C40 (cantidad) + Stratocaster MX24001003. */
    private String reposicionJson(int cantidadC40) {
        return """
                {"origenId":%d,"destinoId":%d,"lineas":[
                  {"productoId":%d,"cantidad":%d},
                  {"productoId":%d,"numerosSerie":["MX24001003"]}]}
                """.formatted(idUbicacion(BODEGA), idUbicacion(TIENDA), idProducto(C40), cantidadC40, idProducto(STRAT));
    }

    private String lineaC40(int cantidad) {
        return """
                {"origenId":%d,"destinoId":%d,"lineas":[{"productoId":%d,"cantidad":%d}]}
                """.formatted(idUbicacion(BODEGA), idUbicacion(TIENDA), idProducto(C40), cantidad);
    }

    /** Prepara una reposición; la Stratocaster solo se incluye una vez porque es una sola unidad. */
    private boolean stratUsada;

    private Long preparar(int cantidadC40) throws Exception {
        String json = stratUsada ? lineaC40(cantidadC40) : reposicionJson(cantidadC40);
        stratUsada = true;
        String cuerpo = crear(bodega(), json).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(cuerpo, "$.id")).longValue();
    }

    private ResultActions crear(String token, String json) throws Exception {
        return mvc.perform(post("/api/transferencias").header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions accion(String token, Long id, String accion) throws Exception {
        return mvc.perform(post("/api/transferencias/{id}/{accion}", id, accion).header(HttpHeaders.AUTHORIZATION, token));
    }

    private String bodega() throws Exception {
        return bearer("bodega@nexusstock.test");
    }

    private String vendedor() throws Exception {
        return bearer("vendedor@nexusstock.test");
    }

    private String bearer(String email) throws Exception {
        String cuerpo = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"contrasena\":\"%s\"}".formatted(email, CONTRASENA_DEMO)))
                .andReturn().getResponse().getContentAsString();
        return "Bearer " + JsonPath.read(cuerpo, "$.tokenAcceso");
    }

    private Long idProducto(String sku) {
        return jdbc.queryForObject("select producto_id from producto where sku = ?", Long.class, sku);
    }

    private Long idUbicacion(String nombre) {
        return jdbc.queryForObject("select ubicacion_id from ubicacion where nombre = ?", Long.class, nombre);
    }

    private int fisica(String sku, String ubicacion) {
        return jdbc.queryForObject("select cantidad_fisica from inventario where producto_id = ? and ubicacion_id = ?",
                Integer.class, idProducto(sku), idUbicacion(ubicacion));
    }

    private String estadoUnidad(String serie) {
        return jdbc.queryForObject("select estado from unidad_serializada where numero_serie = ?", String.class, serie);
    }

    private long contarAuditoria(String accion) {
        return jdbc.queryForObject("select count(*) from auditoria where accion = ?", Long.class, accion);
    }
}
