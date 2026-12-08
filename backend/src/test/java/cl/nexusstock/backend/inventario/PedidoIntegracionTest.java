package cl.nexusstock.backend.inventario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;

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
 * Criterios de aceptación de HU-05 (pedido web que reserva stock) contra un PostgreSQL real.
 * Cada prueba se revierte al terminar.
 *
 * <p>Saldos usados: Yamaha C40 (10 en bodega, 6 en tienda, $129.990), Marshall MG30 (4 en bodega,
 * 2 en tienda), Gibson Les Paul serializada (una sola unidad, 224530118, en tienda).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class PedidoIntegracionTest {

    private static final String CONTRASENA_DEMO = "Nexus2026!";
    private static final String C40 = "GUI-YAM-C40";
    private static final String MG30 = "AMP-MAR-MG30";
    private static final String GIBSON = "GUI-GIB-LP";
    private static final String TIENDA = "Tienda Central";
    private static final String BODEGA = "Bodega Central";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PedidoService pedidos;

    @Nested
    class Crear {

        @Test
        void el_pedido_reserva_el_stock_en_bodega_por_quince_minutos_sin_moverlo() throws Exception {
            Instant antes = Instant.now();
            String cuerpo = crear(cliente(), linea(C40, 2))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.codigo", startsWith("PED-")))
                    .andExpect(jsonPath("$.estado").value("PENDIENTE_PAGO"))
                    .andExpect(jsonPath("$.cliente").value("Cliente Demo"))
                    .andExpect(jsonPath("$.total").value(259980.0))
                    .andExpect(jsonPath("$.lineas[0].precioUnitario").value(129990.0))
                    .andExpect(jsonPath("$.lineas[0].reservas[0].ubicacion").value(BODEGA))
                    .andExpect(jsonPath("$.lineas[0].reservas[0].estado").value("ACTIVA"))
                    .andReturn().getResponse().getContentAsString();

            Instant vence = Instant.parse(JsonPath.read(cuerpo, "$.venceEn"));
            assertThat(Duration.between(antes, vence)).isBetween(Duration.ofMinutes(14), Duration.ofMinutes(16));
            assertThat(reservada(C40, BODEGA)).isEqualTo(2);
            assertThat(fisica(C40, BODEGA)).isEqualTo(10);
            assertThat(contarAuditoria("PEDIDO_CREADO")).isEqualTo(1);
            mvc.perform(get("/api/inventario").header(HttpHeaders.AUTHORIZATION, vendedor())
                            .param("texto", C40).param("ubicacionId", idUbicacion(BODEGA).toString()))
                    .andExpect(jsonPath("$.contenido[0].reservada").value(2))
                    .andExpect(jsonPath("$.contenido[0].disponible").value(8));
        }

        @Test
        void si_bodega_no_tiene_se_reserva_en_tienda_la_unidad_concreta() throws Exception {
            crear(cliente(), linea(GIBSON, 1))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.lineas[0].reservas[0].ubicacion").value(TIENDA))
                    .andExpect(jsonPath("$.lineas[0].reservas[0].numeroSerie").value("224530118"));

            assertThat(estadoUnidad("224530118")).isEqualTo("RESERVADA");
            assertThat(reservada(GIBSON, TIENDA)).isEqualTo(1);
        }

        @Test
        void la_ultima_unidad_reservada_ya_no_se_puede_comprar() throws Exception {
            crear(cliente(), linea(GIBSON, 1)).andExpect(status().isCreated());

            crear(cliente(), linea(GIBSON, 1))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("Guitarra eléctrica Gibson Les Paul Standard está agotado."));
        }

        @Test
        void una_linea_se_reserva_completa_en_una_sola_ubicacion() throws Exception {
            crear(cliente(), linea(MG30, 5))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value(
                            "No hay stock suficiente de Amplificador Marshall MG30GFX: puedes comprar hasta 4 y pediste 5."));
        }

        @Test
        void el_pedido_conserva_el_precio_de_cuando_se_compro() throws Exception {
            Long id = crearPedido(C40, 1);
            jdbc.update("update producto set precio = 150000 where sku = ?", C40);

            mvc.perform(get("/api/pedidos/{id}", id).header(HttpHeaders.AUTHORIZATION, cliente()))
                    .andExpect(jsonPath("$.lineas[0].precioUnitario").value(129990.0))
                    .andExpect(jsonPath("$.total").value(129990.0));
        }

        @Test
        void un_producto_desactivado_o_repetido_no_se_puede_pedir() throws Exception {
            jdbc.update("update producto set activo = false where sku = ?", MG30);
            crear(cliente(), linea(MG30, 1))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.detail").value("Amplificador Marshall MG30GFX ya no está a la venta."));
            crear(cliente(), """
                    {"lineas":[{"productoId":%d,"cantidad":1},{"productoId":%1$d,"cantidad":2}]}
                    """.formatted(idProducto(C40)))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.type", endsWith("producto-repetido")));
        }

        @Test
        void valida_las_cantidades_y_solo_un_cliente_puede_comprar() throws Exception {
            crear(cliente(), "{\"lineas\":[]}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errores.lineas").value("Agrega al menos un producto."));
            crear(cliente(), linea(C40, 0))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errores['lineas[0].cantidad']").value("La cantidad debe ser mayor que cero."));
            crear(vendedor(), linea(C40, 1)).andExpect(status().isForbidden());
        }

        @Test
        void el_stock_reservado_no_se_puede_sacar_por_otro_canal() throws Exception {
            crearPedido(MG30, 4);

            mvc.perform(post("/api/inventario/movimientos").header(HttpHeaders.AUTHORIZATION, bearer("bodega@nexusstock.test"))
                            .contentType(MediaType.APPLICATION_JSON).content("""
                                    {"tipo":"SALIDA","productoId":%d,"ubicacionId":%d,"cantidad":1,"motivo":"Venta mayorista"}
                                    """.formatted(idProducto(MG30), idUbicacion(BODEGA))))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value(
                            "Stock disponible insuficiente de AMP-MAR-MG30 en Bodega Central: hay 0 y se pidieron 1."));
        }
    }

    @Nested
    class Consultar {

        @Test
        void el_cliente_ve_sus_pedidos_y_el_personal_puede_consultarlos() throws Exception {
            Long id = crearPedido(C40, 1);

            mvc.perform(get("/api/pedidos/mios").header(HttpHeaders.AUTHORIZATION, cliente()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.contenido", hasSize(1)))
                    .andExpect(jsonPath("$.contenido[0].id").value(id));
            mvc.perform(get("/api/pedidos/{id}", id).header(HttpHeaders.AUTHORIZATION, vendedor()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.venceEn", notNullValue()));
        }

        @Test
        void un_cliente_no_ve_pedidos_ajenos() throws Exception {
            Long ajeno = jdbc.queryForObject("""
                    insert into pedido (usuario_id, total)
                    select usuario_id, 0 from usuario where email = 'admin@nexusstock.test' returning pedido_id
                    """, Long.class);

            mvc.perform(get("/api/pedidos/{id}", ajeno).header(HttpHeaders.AUTHORIZATION, cliente()))
                    .andExpect(status().isNotFound());
            mvc.perform(post("/api/pedidos/{id}/cancelar", ajeno).header(HttpHeaders.AUTHORIZATION, cliente()))
                    .andExpect(status().isNotFound());
        }
    }

    @Nested
    class CancelarYVencer {

        @Test
        void al_cancelar_el_stock_vuelve_a_estar_disponible() throws Exception {
            Long id = crearPedido(GIBSON, 1);

            cancelar(id)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.estado").value("CANCELADO"))
                    .andExpect(jsonPath("$.lineas[0].reservas[0].estado").value("LIBERADA"));

            assertThat(reservada(GIBSON, TIENDA)).isZero();
            assertThat(estadoUnidad("224530118")).isEqualTo("DISPONIBLE");
            assertThat(contarAuditoria("PEDIDO_CANCELADO")).isEqualTo(1);
            cancelar(id)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value(
                            "El pedido " + PedidoService.codigo(id) + " está cancelado: solo se puede cancelar un pedido pendiente de pago."));
        }

        @Test
        void una_reserva_vencida_se_libera_una_sola_vez() throws Exception {
            Long id = crearPedido(C40, 3);
            vencer(id);

            assertThat(pedidos.liberarVencidas()).isEqualTo(1);
            assertThat(pedidos.liberarVencidas()).isZero();

            assertThat(reservada(C40, BODEGA)).isZero();
            assertThat(estadoPedido(id)).isEqualTo("EXPIRADO");
            assertThat(jdbc.queryForObject("select estado from reserva_stock where pedido_id = ?", String.class, id))
                    .isEqualTo("VENCIDA");
            assertThat(jdbc.queryForObject("""
                    select count(*) from auditoria where accion = 'PEDIDO_EXPIRADO' and usuario_id is null
                    """, Integer.class)).isEqualTo(1);
        }

        @Test
        void no_se_libera_una_reserva_con_pago_en_verificacion() throws Exception {
            Long id = crearPedido(C40, 1);
            vencer(id);
            jdbc.update("""
                    insert into intento_pago (pedido_id, idempotency_key, estado, monto)
                    values (?, gen_random_uuid(), 'POR_VERIFICAR', 129990)
                    """, id);

            assertThat(pedidos.liberarVencidas()).isZero();
            assertThat(estadoPedido(id)).isEqualTo("PENDIENTE_PAGO");
            assertThat(reservada(C40, BODEGA)).isEqualTo(1);
        }

        private void vencer(Long id) {
            jdbc.update("""
                    update reserva_stock set creado_en = now() - interval '20 minutes', vence_en = now() - interval '5 minutes'
                     where pedido_id = ?
                    """, id);
        }
    }

    // --- Apoyo ---------------------------------------------------------------------------------------

    private String linea(String sku, int cantidad) {
        return "{\"lineas\":[{\"productoId\":%d,\"cantidad\":%d}]}".formatted(idProducto(sku), cantidad);
    }

    private Long crearPedido(String sku, int cantidad) throws Exception {
        String cuerpo = crear(cliente(), linea(sku, cantidad)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(cuerpo, "$.id")).longValue();
    }

    private ResultActions crear(String token, String json) throws Exception {
        return mvc.perform(post("/api/pedidos").header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions cancelar(Long id) throws Exception {
        return mvc.perform(post("/api/pedidos/{id}/cancelar", id).header(HttpHeaders.AUTHORIZATION, cliente()));
    }

    private String cliente() throws Exception {
        return bearer("cliente@nexusstock.test");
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

    private int reservada(String sku, String ubicacion) {
        return jdbc.queryForObject("select cantidad_reservada from inventario where producto_id = ? and ubicacion_id = ?",
                Integer.class, idProducto(sku), idUbicacion(ubicacion));
    }

    private String estadoUnidad(String serie) {
        return jdbc.queryForObject("select estado from unidad_serializada where numero_serie = ?", String.class, serie);
    }

    private String estadoPedido(Long id) {
        return jdbc.queryForObject("select estado from pedido where pedido_id = ?", String.class, id);
    }

    private long contarAuditoria(String accion) {
        return jdbc.queryForObject("select count(*) from auditoria where accion = ?", Long.class, accion);
    }
}
