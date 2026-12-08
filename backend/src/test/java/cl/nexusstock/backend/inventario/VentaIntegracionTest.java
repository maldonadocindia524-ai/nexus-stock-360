package cl.nexusstock.backend.inventario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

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
 * Criterios de aceptación de HU-09 (venta presencial en el POS), contra un PostgreSQL real. Cada prueba
 * se revierte al terminar.
 *
 * <p>Saldos de la tienda usados: Yamaha C40 (6, $129.990), Marshall MG30 (2), Fender Stratocaster
 * serializada (MX24001001 y MX24001002) y la única Gibson Les Paul (224530118).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class VentaIntegracionTest {

    private static final String CONTRASENA_DEMO = "Nexus2026!";
    private static final String TIENDA = "Tienda Central";
    private static final String VENDEDOR = "vendedor@nexusstock.test";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Nested
    class Registrar {

        @Test
        void la_venta_queda_pendiente_y_aparta_el_stock_de_la_tienda() throws Exception {
            vender(VENDEDOR, linea("GUI-YAM-C40", 2), serie("GUI-FEN-STRAT", "MX24001001"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.codigo", startsWith("VTA-")))
                    .andExpect(jsonPath("$.canal").value("POS"))
                    .andExpect(jsonPath("$.estado").value("PENDIENTE_PAGO"))
                    .andExpect(jsonPath("$.vendedor").value("Venta Demo"))
                    .andExpect(jsonPath("$.dispositivo").value("POS-01 Mesón principal"))
                    .andExpect(jsonPath("$.ubicacion").value(TIENDA))
                    .andExpect(jsonPath("$.total").value(129990 * 2 + precio("GUI-FEN-STRAT")))
                    .andExpect(jsonPath("$.lineas", hasSize(2)));

            assertThat(saldo("GUI-YAM-C40", "cantidad_reservada")).isEqualTo(2);
            assertThat(saldo("GUI-YAM-C40", "cantidad_fisica")).isEqualTo(6);
            assertThat(estadoUnidad("MX24001001")).isEqualTo("RESERVADA");
            assertThat(contar("select count(*) from movimiento_inventario where tipo = 'VENTA'")).isZero();
            assertThat(contar("select count(*) from auditoria where accion = 'VENTA_CREADA'")).isEqualTo(1);
        }

        @Test
        void no_se_vende_mas_de_lo_disponible_en_la_tienda() throws Exception {
            vender(VENDEDOR, linea("AMP-MAR-MG30", 3))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("Stock disponible insuficiente de AMP-MAR-MG30 en Tienda Central: hay 2 y se pidieron 3."));
        }

        @Test
        void la_unidad_entregada_debe_estar_en_la_tienda() throws Exception {
            vender(VENDEDOR, serie("GUI-FEN-STRAT", "MX24001003"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type", endsWith("unidad-no-disponible")));
        }

        @Test
        void un_producto_serializado_exige_sus_numeros_de_serie() throws Exception {
            vender(VENDEDOR, linea("GUI-FEN-STRAT", 1))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.type", endsWith("series-obligatorias")));
        }

        @Test
        void lo_apartado_en_el_pos_no_se_puede_comprar_en_la_web() throws Exception {
            vender(VENDEDOR, serie("GUI-GIB-LP", "224530118")).andExpect(status().isCreated());

            mvc.perform(post("/api/pedidos").header(HttpHeaders.AUTHORIZATION, bearer("cliente@nexusstock.test"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"lineas\":[{\"productoId\":%d,\"cantidad\":1}]}".formatted(idProducto("GUI-GIB-LP"))))
                    .andExpect(status().isConflict());
        }

        @Test
        void solo_quien_atiende_el_meson_vende() throws Exception {
            vender("bodega@nexusstock.test", linea("GUI-YAM-C40", 1)).andExpect(status().isForbidden());
            vender("cliente@nexusstock.test", linea("GUI-YAM-C40", 1)).andExpect(status().isForbidden());
            vender("supervisor@nexusstock.test", linea("GUI-YAM-C40", 1)).andExpect(status().isCreated());
        }

        @Test
        void se_listan_los_puntos_de_venta() throws Exception {
            mvc.perform(get("/api/pos/dispositivos").header(HttpHeaders.AUTHORIZATION, bearer(VENDEDOR)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].nombre").value("POS-01 Mesón principal"))
                    .andExpect(jsonPath("$[0].ubicacion.nombre").value(TIENDA));
        }
    }

    @Nested
    class Cobrar {

        @Test
        void al_aprobarse_el_pago_la_venta_se_confirma_y_el_stock_sale() throws Exception {
            Long venta = idDe(vender(VENDEDOR, linea("GUI-YAM-C40", 2), serie("GUI-FEN-STRAT", "MX24001001")));

            pagar(venta, UUID.randomUUID(), "APROBAR").andExpect(status().isCreated())
                    .andExpect(jsonPath("$.estado").value("APROBADO"))
                    .andExpect(jsonPath("$.ventaId").value(venta));

            assertThat(estadoVenta(venta)).isEqualTo("CONFIRMADA");
            assertThat(saldo("GUI-YAM-C40", "cantidad_fisica")).isEqualTo(4);
            assertThat(saldo("GUI-YAM-C40", "cantidad_reservada")).isZero();
            assertThat(saldo("GUI-FEN-STRAT", "cantidad_fisica")).isEqualTo(1);
            assertThat(estadoUnidad("MX24001001")).isEqualTo("VENDIDA");
            assertThat(contar("select count(*) from movimiento_inventario where tipo = 'VENTA' and referencia = '"
                    + Ventas.codigo(venta) + "'")).isEqualTo(2);
            assertThat(contar("select count(*) from auditoria where accion = 'VENTA_CONFIRMADA'")).isEqualTo(1);

            mvc.perform(get("/api/ventas/{id}", venta).header(HttpHeaders.AUTHORIZATION, bearer(VENDEDOR)))
                    .andExpect(jsonPath("$.estado").value("CONFIRMADA"))
                    .andExpect(jsonPath("$.pagos[0].estado").value("APROBADO"))
                    .andExpect(jsonPath("$.lineas[?(@.numeroSerie == 'MX24001001')]", hasSize(1)));
        }

        @Test
        void un_pago_rechazado_deja_la_venta_pendiente_y_se_reintenta() throws Exception {
            Long venta = idDe(vender(VENDEDOR, linea("GUI-YAM-C40", 1)));

            pagar(venta, UUID.randomUUID(), "RECHAZAR").andExpect(jsonPath("$.estado").value("RECHAZADO"));
            assertThat(estadoVenta(venta)).isEqualTo("PENDIENTE_PAGO");
            assertThat(saldo("GUI-YAM-C40", "cantidad_reservada")).isEqualTo(1);

            pagar(venta, UUID.randomUUID(), "APROBAR").andExpect(jsonPath("$.estado").value("APROBADO"));
            assertThat(estadoVenta(venta)).isEqualTo("CONFIRMADA");
        }

        @Test
        void una_venta_confirmada_no_se_cobra_ni_se_anula() throws Exception {
            Long venta = idDe(vender(VENDEDOR, linea("GUI-YAM-C40", 1)));
            pagar(venta, UUID.randomUUID(), "APROBAR");

            pagar(venta, UUID.randomUUID(), "APROBAR")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("La venta " + Ventas.codigo(venta)
                            + " está confirmada: solo se cobra una venta pendiente de pago."));
            anular(venta).andExpect(status().isConflict()).andExpect(jsonPath("$.type", endsWith("venta-no-anulable")));
        }

        @Test
        void un_cliente_no_cobra_ventas_del_pos() throws Exception {
            Long venta = idDe(vender(VENDEDOR, linea("GUI-YAM-C40", 1)));

            mvc.perform(post("/api/pagos").header(HttpHeaders.AUTHORIZATION, bearer("cliente@nexusstock.test"))
                            .contentType(MediaType.APPLICATION_JSON).content(cuerpoPago(venta, UUID.randomUUID(), "APROBAR")))
                    .andExpect(status().isNotFound());
        }
    }

    @Nested
    class Anular {

        @Test
        void anular_devuelve_el_stock_y_la_unidad_se_puede_vender_otra_vez() throws Exception {
            Long venta = idDe(vender(VENDEDOR, linea("GUI-YAM-C40", 2), serie("GUI-GIB-LP", "224530118")));

            anular(venta).andExpect(status().isOk()).andExpect(jsonPath("$.estado").value("ANULADA"))
                    .andExpect(jsonPath("$.lineas", hasSize(2)));

            assertThat(saldo("GUI-YAM-C40", "cantidad_reservada")).isZero();
            assertThat(saldo("GUI-GIB-LP", "cantidad_reservada")).isZero();
            assertThat(estadoUnidad("224530118")).isEqualTo("DISPONIBLE");
            assertThat(contar("select count(*) from auditoria where accion = 'VENTA_ANULADA'")).isEqualTo(1);
            vender(VENDEDOR, serie("GUI-GIB-LP", "224530118")).andExpect(status().isCreated());
        }

        @Test
        void no_se_anula_con_un_pago_en_curso() throws Exception {
            Long venta = idDe(vender(VENDEDOR, linea("GUI-YAM-C40", 1)));
            Long pago = idDe(pagar(venta, UUID.randomUUID(), "SIN_RESPUESTA"));

            anular(venta)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("La venta " + Ventas.codigo(venta) + " tiene el pago "
                            + PagoService.codigo(pago) + " en curso: resuélvelo o cancélalo antes de anularla."));
            assertThat(saldo("GUI-YAM-C40", "cantidad_reservada")).isEqualTo(1);
        }

        @Test
        void el_bodeguero_no_anula_ventas() throws Exception {
            Long venta = idDe(vender(VENDEDOR, linea("GUI-YAM-C40", 1)));

            mvc.perform(post("/api/ventas/{id}/anular", venta).header(HttpHeaders.AUTHORIZATION, bearer("bodega@nexusstock.test")))
                    .andExpect(status().isForbidden());
        }
    }

    // --- Apoyo ---------------------------------------------------------------------------------------

    private String linea(String sku, int cantidad) {
        return "{\"productoId\":%d,\"cantidad\":%d}".formatted(idProducto(sku), cantidad);
    }

    private String serie(String sku, String numeroSerie) {
        return "{\"productoId\":%d,\"numerosSerie\":[\"%s\"]}".formatted(idProducto(sku), numeroSerie);
    }

    private ResultActions vender(String email, String... lineas) throws Exception {
        return mvc.perform(post("/api/ventas").header(HttpHeaders.AUTHORIZATION, bearer(email))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"dispositivoId\":%d,\"lineas\":[%s]}".formatted(pos(), String.join(",", lineas))));
    }

    private ResultActions pagar(Long venta, UUID clave, String respuesta) throws Exception {
        return mvc.perform(post("/api/pagos").header(HttpHeaders.AUTHORIZATION, bearer(VENDEDOR))
                .contentType(MediaType.APPLICATION_JSON).content(cuerpoPago(venta, clave, respuesta)));
    }

    private static String cuerpoPago(Long venta, UUID clave, String respuesta) {
        return "{\"ventaId\":%d,\"idempotencyKey\":\"%s\",\"respuesta\":\"%s\"}".formatted(venta, clave, respuesta);
    }

    private ResultActions anular(Long venta) throws Exception {
        return mvc.perform(post("/api/ventas/{id}/anular", venta).header(HttpHeaders.AUTHORIZATION, bearer(VENDEDOR)));
    }

    private static Long idDe(ResultActions resultado) throws Exception {
        return ((Number) JsonPath.read(resultado.andReturn().getResponse().getContentAsString(), "$.id")).longValue();
    }

    private String bearer(String email) throws Exception {
        String cuerpo = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"contrasena\":\"%s\"}".formatted(email, CONTRASENA_DEMO)))
                .andReturn().getResponse().getContentAsString();
        return "Bearer " + JsonPath.read(cuerpo, "$.tokenAcceso");
    }

    private Long pos() {
        return jdbc.queryForObject("select dispositivo_id from dispositivo_pos where nombre = 'POS-01 Mesón principal'", Long.class);
    }

    private Long idProducto(String sku) {
        return jdbc.queryForObject("select producto_id from producto where sku = ?", Long.class, sku);
    }

    private double precio(String sku) {
        return jdbc.queryForObject("select precio from producto where sku = ?", Double.class, sku);
    }

    private int saldo(String sku, String columna) {
        return jdbc.queryForObject("""
                select %s from inventario i join ubicacion u on u.ubicacion_id = i.ubicacion_id
                 where i.producto_id = ? and u.nombre = ?
                """.formatted(columna), Integer.class, idProducto(sku), TIENDA);
    }

    private String estadoUnidad(String numeroSerie) {
        return jdbc.queryForObject("select estado from unidad_serializada where numero_serie = ?", String.class, numeroSerie);
    }

    private String estadoVenta(Long id) {
        return jdbc.queryForObject("select estado from venta where venta_id = ?", String.class, id);
    }

    private long contar(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }
}
