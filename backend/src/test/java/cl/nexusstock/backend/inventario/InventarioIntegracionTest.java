package cl.nexusstock.backend.inventario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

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
 * Criterios de aceptación de HU-03 (recepciones, salidas y ajustes trazables) contra un PostgreSQL real.
 * Parte de los saldos de los datos de prueba; cada prueba se revierte al terminar.
 *
 * <p>Saldos usados: Guitarra clásica Yamaha C40 (6 en tienda, 10 en bodega) y Fender Stratocaster
 * serializada (MX24001001 y MX24001002 en tienda, MX24001003 en bodega).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class InventarioIntegracionTest {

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
    class Consulta {

        @Test
        void el_personal_consulta_el_stock_por_ubicacion_con_su_disponible() throws Exception {
            mvc.perform(get("/api/inventario").header(HttpHeaders.AUTHORIZATION, bearer("vendedor@nexusstock.test"))
                            .param("texto", "yamaha c40").param("ubicacionId", idUbicacion(TIENDA).toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElementos").value(1))
                    .andExpect(jsonPath("$.contenido[0].producto.sku").value(C40))
                    .andExpect(jsonPath("$.contenido[0].ubicacion.nombre").value(TIENDA))
                    .andExpect(jsonPath("$.contenido[0].fisica").value(6))
                    .andExpect(jsonPath("$.contenido[0].disponible").value(6));
        }

        @Test
        void la_busqueda_no_distingue_tildes() throws Exception {
            mvc.perform(get("/api/inventario").header(HttpHeaders.AUTHORIZATION, bodega()).param("texto", "clasica"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElementos").value(2))
                    .andExpect(jsonPath("$.contenido[0].producto.nombre").value("Guitarra clásica Yamaha C40"));
        }

        @Test
        void el_cliente_no_ve_el_inventario() throws Exception {
            mvc.perform(get("/api/inventario").header(HttpHeaders.AUTHORIZATION, bearer("cliente@nexusstock.test")))
                    .andExpect(status().isForbidden());
        }

        @Test
        void lista_las_ubicaciones_y_las_unidades_disponibles_de_un_producto_serializado() throws Exception {
            mvc.perform(get("/api/ubicaciones").header(HttpHeaders.AUTHORIZATION, bodega()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", hasSize(2)));
            mvc.perform(get("/api/inventario/unidades").header(HttpHeaders.AUTHORIZATION, bodega())
                            .param("productoId", idProducto(STRAT).toString())
                            .param("ubicacionId", idUbicacion(TIENDA).toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[*].numeroSerie").value(org.hamcrest.Matchers.contains("MX24001001", "MX24001002")));
        }

        @Test
        void lo_reservado_y_lo_asignado_a_cupos_offline_no_esta_disponible() throws Exception {
            jdbc.update("update inventario set cantidad_reservada = 3 where producto_id = ? and ubicacion_id = ?",
                    idProducto(C40), idUbicacion(TIENDA));
            asignarCupoOffline(C40, 2);

            mvc.perform(get("/api/inventario").header(HttpHeaders.AUTHORIZATION, bodega())
                            .param("texto", C40).param("ubicacionId", idUbicacion(TIENDA).toString()))
                    .andExpect(jsonPath("$.contenido[0].fisica").value(6))
                    .andExpect(jsonPath("$.contenido[0].reservada").value(3))
                    .andExpect(jsonPath("$.contenido[0].asignadaOffline").value(2))
                    .andExpect(jsonPath("$.contenido[0].disponible").value(1));

            registrar(bodega(), cantidadJson("SALIDA", C40, TIENDA, 2, "Merma"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("Stock disponible insuficiente de GUI-YAM-C40 en Tienda Central: hay 1 y se pidieron 2."));
            registrar(bodega(), cantidadJson("SALIDA", C40, TIENDA, 1, "Merma"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.saldo.fisica").value(5))
                    .andExpect(jsonPath("$.saldo.disponible").value(0));
        }
    }

    @Nested
    class Recepcion {

        @Test
        void bodega_recibe_mercaderia_y_queda_el_movimiento_y_la_auditoria() throws Exception {
            registrar(bodega(), """
                    {"tipo":"ENTRADA","productoId":%d,"ubicacionId":%d,"cantidad":5,"referencia":"Guía 1520"}
                    """.formatted(idProducto(C40), idUbicacion(TIENDA)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.movimientos", hasSize(1)))
                    .andExpect(jsonPath("$.saldo.fisica").value(11))
                    .andExpect(jsonPath("$.saldo.disponible").value(11));

            assertThat(jdbc.queryForObject("""
                    select tipo || '|' || cantidad || '|' || referencia || '|' || us.email
                      from movimiento_inventario m join usuario us on us.usuario_id = m.usuario_id
                     order by movimiento_id desc limit 1
                    """, String.class)).isEqualTo("ENTRADA|5|Guía 1520|bodega@nexusstock.test");
            assertThat(contarAuditoria("INVENTARIO_ENTRADA")).isEqualTo(1);
        }

        @Test
        void recibir_un_producto_serializado_crea_una_unidad_y_un_movimiento_por_numero_de_serie() throws Exception {
            registrar(bodega(), seriesJson("ENTRADA", STRAT, BODEGA, List.of("MX25000001", "MX25000002"), null))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.movimientos", hasSize(2)))
                    .andExpect(jsonPath("$.saldo.fisica").value(3));

            assertThat(jdbc.queryForObject("""
                    select count(*) from unidad_serializada
                     where numero_serie in ('MX25000001', 'MX25000002') and estado = 'DISPONIBLE'
                    """, Integer.class)).isEqualTo(2);
        }

        @Test
        void la_recepcion_crea_el_saldo_si_el_producto_no_estaba_en_esa_ubicacion() throws Exception {
            registrar(bodega(), seriesJson("ENTRADA", "GUI-GIB-LP", BODEGA, List.of("224530200"), null))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.saldo.ubicacion.nombre").value(BODEGA))
                    .andExpect(jsonPath("$.saldo.fisica").value(1));
        }

        @Test
        void un_numero_de_serie_ya_registrado_responde_409_y_no_cambia_el_stock() throws Exception {
            registrar(bodega(), seriesJson("ENTRADA", STRAT, BODEGA, List.of("MX25000009", "MX24001001"), null))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("Estos números de serie ya están registrados: MX24001001."));

            assertThat(fisica(STRAT, BODEGA)).isEqualTo(1);
        }

        @Test
        void las_series_deben_corresponder_a_como_se_controla_el_producto() throws Exception {
            registrar(bodega(), cantidadJson("ENTRADA", STRAT, TIENDA, 1, null))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.endsWith("series-obligatorias")));
            registrar(bodega(), seriesJson("ENTRADA", C40, TIENDA, List.of("ABC123"), null))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.endsWith("sin-numero-serie")));
            registrar(bodega(), seriesJson("ENTRADA", STRAT, TIENDA, List.of("MX1", "MX1"), null))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.detail").value("El número de serie MX1 está repetido."));
        }

        @Test
        void no_se_ingresa_stock_a_un_producto_desactivado_ni_a_uno_inexistente() throws Exception {
            jdbc.update("update producto set activo = false where sku = ?", C40);
            registrar(bodega(), cantidadJson("ENTRADA", C40, TIENDA, 1, null))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.endsWith("producto-desactivado")));
            registrar(bodega(), """
                    {"tipo":"ENTRADA","productoId":999999,"ubicacionId":%d,"cantidad":1}
                    """.formatted(idUbicacion(TIENDA)))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.endsWith("producto-inexistente")));
        }

        @Test
        void los_datos_invalidos_responden_400_con_el_error_de_cada_campo() throws Exception {
            registrar(bodega(), """
                    {"tipo":"ENTRADA","ubicacionId":%d,"cantidad":0}
                    """.formatted(idUbicacion(TIENDA)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errores.productoId").value("Indica el producto."))
                    .andExpect(jsonPath("$.errores.cantidad").value("La cantidad debe ser mayor que cero."));
        }
    }

    @Nested
    class Salida {

        @Test
        void una_salida_exige_motivo() throws Exception {
            registrar(bodega(), cantidadJson("SALIDA", C40, TIENDA, 1, "  "))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.detail").value("Indica el motivo de la salida o del ajuste."));
        }

        @Test
        void una_salida_con_motivo_resta_stock_y_se_audita() throws Exception {
            registrar(bodega(), cantidadJson("SALIDA", C40, TIENDA, 2, "Devolución a proveedor"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.saldo.fisica").value(4));

            assertThat(jdbc.queryForObject("select motivo from movimiento_inventario order by movimiento_id desc limit 1",
                    String.class)).isEqualTo("Devolución a proveedor");
            assertThat(contarAuditoria("INVENTARIO_SALIDA")).isEqualTo(1);
        }

        @Test
        void no_se_puede_sacar_mas_de_lo_disponible() throws Exception {
            long movimientosAntes = contarMovimientos();

            registrar(bodega(), cantidadJson("SALIDA", C40, TIENDA, 7, "Merma"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("Stock disponible insuficiente de GUI-YAM-C40 en Tienda Central: hay 6 y se pidieron 7."));

            assertThat(fisica(C40, TIENDA)).isEqualTo(6);
            assertThat(contarMovimientos()).isEqualTo(movimientosAntes);
        }

        @Test
        void la_salida_de_una_unidad_serializada_la_da_de_baja() throws Exception {
            registrar(bodega(), seriesJson("SALIDA", STRAT, TIENDA, List.of("MX24001001"), "Falla de fábrica"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.saldo.fisica").value(1));

            assertThat(jdbc.queryForObject("select estado from unidad_serializada where numero_serie = 'MX24001001'",
                    String.class)).isEqualTo("BAJA");
        }

        @Test
        void una_unidad_que_esta_en_otra_ubicacion_no_puede_salir() throws Exception {
            registrar(bodega(), seriesJson("SALIDA", STRAT, TIENDA, List.of("MX24001003"), "Falla"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("Estas unidades no están disponibles en Tienda Central: MX24001003."));
        }
    }

    @Nested
    class Ajuste {

        @Test
        void bodega_no_puede_ajustar_el_inventario() throws Exception {
            registrar(bodega(), cantidadJson("AJUSTE_NEGATIVO", C40, TIENDA, 1, "Conteo"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.detail").value("Solo supervisión o administración pueden ajustar el inventario."));
            assertThat(fisica(C40, TIENDA)).isEqualTo(6);
        }

        @Test
        void supervision_ajusta_con_motivo_y_queda_registrado_quien_lo_autorizo() throws Exception {
            registrar(bearer("supervisor@nexusstock.test"), cantidadJson("AJUSTE_NEGATIVO", C40, TIENDA, 1, "Conteo del 07-12: falta 1"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.saldo.fisica").value(5));
            registrar(admin(), cantidadJson("AJUSTE_POSITIVO", C40, BODEGA, 2, "Conteo del 07-12: sobran 2"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.saldo.fisica").value(12));

            assertThat(jdbc.queryForObject("""
                    select us.email from movimiento_inventario m join usuario us on us.usuario_id = m.usuario_id
                     where m.tipo = 'AJUSTE_NEGATIVO' order by m.movimiento_id desc limit 1
                    """, String.class)).isEqualTo("supervisor@nexusstock.test");
            assertThat(contarAuditoria("INVENTARIO_AJUSTE_NEGATIVO")).isEqualTo(1);
            assertThat(contarAuditoria("INVENTARIO_AJUSTE_POSITIVO")).isEqualTo(1);
        }

        @Test
        void el_vendedor_no_registra_movimientos_y_el_rol_se_revisa_antes_que_los_datos() throws Exception {
            registrar(bearer("vendedor@nexusstock.test"), "{}")
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    class Historial {

        @Test
        void el_historial_muestra_lo_mas_reciente_primero_con_el_responsable() throws Exception {
            registrar(bodega(), cantidadJson("ENTRADA", C40, TIENDA, 3, null)).andExpect(status().isCreated());
            registrar(bodega(), cantidadJson("SALIDA", C40, TIENDA, 1, "Uso en vitrina")).andExpect(status().isCreated());

            mvc.perform(get("/api/inventario/movimientos").header(HttpHeaders.AUTHORIZATION, bearer("vendedor@nexusstock.test"))
                            .param("productoId", idProducto(C40).toString())
                            .param("ubicacionId", idUbicacion(TIENDA).toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElementos").value(3))
                    .andExpect(jsonPath("$.contenido[0].tipo").value("SALIDA"))
                    .andExpect(jsonPath("$.contenido[0].motivo").value("Uso en vitrina"))
                    .andExpect(jsonPath("$.contenido[0].usuario").value("Bodega Demo"))
                    .andExpect(jsonPath("$.contenido[1].tipo").value("ENTRADA"))
                    .andExpect(jsonPath("$.contenido[2].referencia").value("CARGA_INICIAL"));
        }
    }

    // --- Ayudas -----------------------------------------------------------------------------------

    private ResultActions registrar(String token, String json) throws Exception {
        return mvc.perform(post("/api/inventario/movimientos").header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String cantidadJson(String tipo, String sku, String ubicacion, int cantidad, String motivo) {
        return """
                {"tipo":"%s","productoId":%d,"ubicacionId":%d,"cantidad":%d,"motivo":%s}
                """.formatted(tipo, idProducto(sku), idUbicacion(ubicacion), cantidad, texto(motivo));
    }

    private String seriesJson(String tipo, String sku, String ubicacion, List<String> series, String motivo) {
        String lista = String.join(",", series.stream().map(serie -> "\"" + serie + "\"").toList());
        return """
                {"tipo":"%s","productoId":%d,"ubicacionId":%d,"numerosSerie":[%s],"motivo":%s}
                """.formatted(tipo, idProducto(sku), idUbicacion(ubicacion), lista, texto(motivo));
    }

    private static String texto(String valor) {
        return valor == null ? "null" : "\"" + valor + "\"";
    }

    /** Cupo offline vigente para el POS de la tienda (lo usará HU-13; aquí solo para medir el disponible). */
    private void asignarCupoOffline(String sku, int cantidad) {
        Long autorizacion = jdbc.queryForObject("""
                insert into autorizacion_offline (dispositivo_id, vence_en, estado)
                select dispositivo_id, now() + interval '24 hours', 'VIGENTE' from dispositivo_pos
                 where nombre = 'POS-01 Mesón principal'
                returning autorizacion_id
                """, Long.class);
        jdbc.update("insert into asignacion_offline (autorizacion_id, producto_id, cantidad_autorizada) values (?, ?, ?)",
                autorizacion, idProducto(sku), cantidad);
    }

    private String bodega() throws Exception {
        return bearer("bodega@nexusstock.test");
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

    private long contarMovimientos() {
        return jdbc.queryForObject("select count(*) from movimiento_inventario", Long.class);
    }

    private long contarAuditoria(String accion) {
        return jdbc.queryForObject("select count(*) from auditoria where accion = ?", Long.class, accion);
    }
}
