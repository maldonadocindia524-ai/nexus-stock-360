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
 * Criterios de aceptación de HU-10 (pago simulado) sobre pedidos web, contra un PostgreSQL real.
 * Cada prueba se revierte al terminar.
 *
 * <p>Saldos usados: Yamaha C40 (10 en bodega, $129.990) y Gibson Les Paul serializada (una unidad en tienda).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class PagoIntegracionTest {

    private static final String CONTRASENA_DEMO = "Nexus2026!";
    private static final String C40 = "GUI-YAM-C40";
    private static final String GIBSON = "GUI-GIB-LP";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PedidoService pedidos;

    @Nested
    class Aprobado {

        @Test
        void al_aprobarse_el_pedido_se_paga_y_el_stock_sale_de_verdad() throws Exception {
            Long pedido = crearPedido(C40, 2);

            pagar(pedido, UUID.randomUUID(), "APROBAR")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.codigo", startsWith("PAG-")))
                    .andExpect(jsonPath("$.estado").value("APROBADO"))
                    .andExpect(jsonPath("$.monto").value(259980.0));

            assertThat(estadoPedido(pedido)).isEqualTo("PAGADO");
            assertThat(jdbc.queryForObject("select estado from reserva_stock where pedido_id = ?", String.class, pedido))
                    .isEqualTo("CONFIRMADA");
            assertThat(saldo(C40, "Bodega Central", "cantidad_fisica")).isEqualTo(8);
            assertThat(saldo(C40, "Bodega Central", "cantidad_reservada")).isZero();
            Long venta = jdbc.queryForObject("""
                    select venta_id from venta where pedido_id = ? and canal = 'WEB' and estado = 'CONFIRMADA' and total = 259980
                    """, Long.class, pedido);
            assertThat(jdbc.queryForObject("""
                    select count(*) from movimiento_inventario where tipo = 'VENTA' and cantidad = 2 and referencia = ?
                    """, Integer.class, Ventas.codigo(venta))).isEqualTo(1);
            assertThat(contarAuditoria("PAGO_APROBADO")).isEqualTo(1);
            assertThat(contarAuditoria("VENTA_CONFIRMADA")).isEqualTo(1);
        }

        @Test
        void la_unidad_serializada_queda_vendida() throws Exception {
            Long pedido = crearPedido(GIBSON, 1);

            pagar(pedido, UUID.randomUUID(), "APROBAR").andExpect(status().isCreated());

            assertThat(jdbc.queryForObject("select estado from unidad_serializada where numero_serie = '224530118'", String.class))
                    .isEqualTo("VENDIDA");
            assertThat(jdbc.queryForObject("""
                    select count(*) from detalle_venta d join unidad_serializada u on u.unidad_id = d.unidad_id
                     where u.numero_serie = '224530118'
                    """, Integer.class)).isEqualTo(1);
            assertThat(saldo(GIBSON, "Tienda Central", "cantidad_fisica")).isZero();
        }

        @Test
        void un_pedido_pagado_no_se_vuelve_a_pagar() throws Exception {
            Long pedido = crearPedido(C40, 1);
            pagar(pedido, UUID.randomUUID(), "APROBAR").andExpect(status().isCreated());

            pagar(pedido, UUID.randomUUID(), "APROBAR")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("El pedido " + PedidoService.codigo(pedido) + " ya no está pendiente de pago."));
        }
    }

    @Nested
    class Idempotencia {

        @Test
        void repetir_la_misma_clave_devuelve_el_mismo_intento_sin_cobrar_dos_veces() throws Exception {
            Long pedido = crearPedido(C40, 1);
            UUID clave = UUID.randomUUID();

            Number primero = JsonPath.read(pagar(pedido, clave, "APROBAR").andExpect(status().isCreated())
                    .andReturn().getResponse().getContentAsString(), "$.id");
            pagar(pedido, clave, "APROBAR")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(primero.longValue()))
                    .andExpect(jsonPath("$.estado").value("APROBADO"));

            assertThat(jdbc.queryForObject("select count(*) from intento_pago where pedido_id = ?", Integer.class, pedido)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from venta where pedido_id = ?", Integer.class, pedido)).isEqualTo(1);
        }

        @Test
        void una_clave_no_sirve_para_pagar_otra_cosa() throws Exception {
            UUID clave = UUID.randomUUID();
            pagar(crearPedido(C40, 1), clave, "RECHAZAR").andExpect(status().isCreated());

            pagar(crearPedido(C40, 1), clave, "APROBAR")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type", endsWith("clave-usada")));
        }
    }

    @Nested
    class OtrosEstados {

        @Test
        void un_pago_rechazado_no_confirma_y_se_puede_reintentar() throws Exception {
            Long pedido = crearPedido(C40, 1);

            pagar(pedido, UUID.randomUUID(), "RECHAZAR").andExpect(jsonPath("$.estado").value("RECHAZADO"));
            assertThat(estadoPedido(pedido)).isEqualTo("PENDIENTE_PAGO");
            assertThat(saldo(C40, "Bodega Central", "cantidad_reservada")).isEqualTo(1);

            pagar(pedido, UUID.randomUUID(), "APROBAR").andExpect(jsonPath("$.estado").value("APROBADO"));
            assertThat(estadoPedido(pedido)).isEqualTo("PAGADO");
        }

        @Test
        void sin_respuesta_queda_por_verificar_y_se_resuelve_sobre_el_mismo_intento() throws Exception {
            Long pedido = crearPedido(C40, 1);
            Long pago = idDe(pagar(pedido, UUID.randomUUID(), "SIN_RESPUESTA").andExpect(jsonPath("$.estado").value("POR_VERIFICAR")));
            assertThat(estadoPedido(pedido)).isEqualTo("PENDIENTE_PAGO");

            pagar(pedido, UUID.randomUUID(), "APROBAR")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("Ya hay un pago por verificar (" + PagoService.codigo(pago)
                            + "): consúltalo o cancélalo antes de intentar otro."));

            resolver(pago, "APROBADO").andExpect(status().isOk()).andExpect(jsonPath("$.estado").value("APROBADO"));
            assertThat(estadoPedido(pedido)).isEqualTo("PAGADO");
            resolver(pago, "RECHAZADO")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("El pago " + PagoService.codigo(pago)
                            + " está aprobado: solo se puede resolver un pago pendiente o por verificar."));
        }

        @Test
        void un_pago_pendiente_se_puede_cancelar_y_el_pedido_sigue_pagable() throws Exception {
            Long pedido = crearPedido(C40, 1);
            Long pago = idDe(pagar(pedido, UUID.randomUUID(), "PENDIENTE").andExpect(jsonPath("$.estado").value("PENDIENTE")));

            mvc.perform(post("/api/pagos/{id}/cancelar", pago).header(HttpHeaders.AUTHORIZATION, cliente()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.estado").value("CANCELADO"));
            pagar(pedido, UUID.randomUUID(), "APROBAR").andExpect(jsonPath("$.estado").value("APROBADO"));

            mvc.perform(get("/api/pedidos/{id}", pedido).header(HttpHeaders.AUTHORIZATION, cliente()))
                    .andExpect(jsonPath("$.pagos", hasSize(2)))
                    .andExpect(jsonPath("$.pagos[0].estado").value("APROBADO"))
                    .andExpect(jsonPath("$.pagos[1].estado").value("CANCELADO"));
        }

        @Test
        void un_pago_por_verificar_mantiene_la_reserva_aunque_venza() throws Exception {
            Long pedido = crearPedido(C40, 1);
            pagar(pedido, UUID.randomUUID(), "SIN_RESPUESTA");
            vencer(pedido);

            assertThat(pedidos.liberarVencidas()).isZero();
            assertThat(saldo(C40, "Bodega Central", "cantidad_reservada")).isEqualTo(1);
        }
    }

    @Nested
    class Reglas {

        @Test
        void no_se_paga_un_pedido_con_la_reserva_vencida() throws Exception {
            Long pedido = crearPedido(C40, 1);
            vencer(pedido);

            pagar(pedido, UUID.randomUUID(), "APROBAR")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("La reserva del pedido " + PedidoService.codigo(pedido)
                            + " venció: haz un pedido nuevo."));
        }

        @Test
        void solo_el_cliente_dueno_paga_su_pedido() throws Exception {
            Long pedido = crearPedido(C40, 1);

            mvc.perform(post("/api/pagos").header(HttpHeaders.AUTHORIZATION, bearer("vendedor@nexusstock.test"))
                            .contentType(MediaType.APPLICATION_JSON).content(cuerpo(pedido, UUID.randomUUID(), "APROBAR")))
                    .andExpect(status().isNotFound());
        }

        @Test
        void se_indica_que_se_paga_y_con_que_clave() throws Exception {
            mvc.perform(post("/api/pagos").header(HttpHeaders.AUTHORIZATION, cliente())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"respuesta\":\"APROBAR\",\"idempotencyKey\":\"%s\"}"
                                    .formatted(UUID.randomUUID())))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.detail").value("Indica qué se paga: un pedido o una venta."));
            mvc.perform(post("/api/pagos").header(HttpHeaders.AUTHORIZATION, cliente())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"pedidoId\":1,\"respuesta\":\"APROBAR\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errores.idempotencyKey").value("Falta la clave de idempotencia."));
        }
    }

    // --- Apoyo ---------------------------------------------------------------------------------------

    private void vencer(Long pedido) {
        jdbc.update("""
                update reserva_stock set creado_en = now() - interval '20 minutes', vence_en = now() - interval '5 minutes'
                 where pedido_id = ?
                """, pedido);
    }

    private Long crearPedido(String sku, int cantidad) throws Exception {
        String respuesta = mvc.perform(post("/api/pedidos").header(HttpHeaders.AUTHORIZATION, cliente())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lineas\":[{\"productoId\":%d,\"cantidad\":%d}]}".formatted(idProducto(sku), cantidad)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(respuesta, "$.id")).longValue();
    }

    private ResultActions pagar(Long pedido, UUID clave, String respuesta) throws Exception {
        return mvc.perform(post("/api/pagos").header(HttpHeaders.AUTHORIZATION, cliente())
                .contentType(MediaType.APPLICATION_JSON).content(cuerpo(pedido, clave, respuesta)));
    }

    private static String cuerpo(Long pedido, UUID clave, String respuesta) {
        return "{\"pedidoId\":%d,\"idempotencyKey\":\"%s\",\"respuesta\":\"%s\"}".formatted(pedido, clave, respuesta);
    }

    private ResultActions resolver(Long pago, String resultado) throws Exception {
        return mvc.perform(post("/api/pagos/{id}/resolver", pago).header(HttpHeaders.AUTHORIZATION, cliente())
                .contentType(MediaType.APPLICATION_JSON).content("{\"resultado\":\"%s\"}".formatted(resultado)));
    }

    private static Long idDe(ResultActions resultado) throws Exception {
        return ((Number) JsonPath.read(resultado.andReturn().getResponse().getContentAsString(), "$.id")).longValue();
    }

    private String cliente() throws Exception {
        return bearer("cliente@nexusstock.test");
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

    private int saldo(String sku, String ubicacion, String columna) {
        return jdbc.queryForObject("""
                select %s from inventario i join ubicacion u on u.ubicacion_id = i.ubicacion_id
                 where i.producto_id = ? and u.nombre = ?
                """.formatted(columna), Integer.class, idProducto(sku), ubicacion);
    }

    private String estadoPedido(Long id) {
        return jdbc.queryForObject("select estado from pedido where pedido_id = ?", String.class, id);
    }

    private long contarAuditoria(String accion) {
        return jdbc.queryForObject("select count(*) from auditoria where accion = ?", Long.class, accion);
    }
}
