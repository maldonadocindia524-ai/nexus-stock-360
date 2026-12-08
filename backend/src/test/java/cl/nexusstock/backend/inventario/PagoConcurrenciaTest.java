package cl.nexusstock.backend.inventario;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import cl.nexusstock.backend.TestcontainersConfiguration;
import cl.nexusstock.backend.comun.ErrorNegocio;
import cl.nexusstock.backend.inventario.PagoDtos.PagoRequest;
import cl.nexusstock.backend.inventario.PagoDtos.RespuestaSimulada;
import cl.nexusstock.backend.inventario.PedidoDtos.LineaPedidoRequest;
import cl.nexusstock.backend.inventario.PedidoDtos.PedidoRequest;

/**
 * Pagos simultáneos con transacciones reales (HU-10): un pedido se cobra una sola vez aunque lleguen dos
 * pagos a la vez, y un reintento simultáneo con la misma clave no crea un segundo intento.
 */
@SpringBootTest(properties = {"nexus.prueba.contexto=concurrencia-pagos", "nexus.reservas.liberacion-automatica=false"})
@Import(TestcontainersConfiguration.class)
class PagoConcurrenciaTest {

    @Autowired
    private PedidoService pedidos;

    @Autowired
    private PagoService pagos;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void dos_pagos_aprobados_simultaneos_cobran_el_pedido_una_sola_vez() throws Exception {
        Long producto = idProducto("ACC-VIC-5A");
        int fisicaAntes = fisicaTotal(producto);
        Long pedido = pedidos.crear(new PedidoRequest(List.of(new LineaPedidoRequest(producto, 3))), cliente()).id();

        List<Boolean> resultados = simultaneos(2, () -> pagos.crear(
                new PagoRequest(pedido, null, UUID.randomUUID(), RespuestaSimulada.APROBAR), cliente(), false));

        assertThat(resultados).containsExactlyInAnyOrder(true, false);
        assertThat(jdbc.queryForObject("select count(*) from intento_pago where pedido_id = ? and estado = 'APROBADO'",
                Integer.class, pedido)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from venta where pedido_id = ?", Integer.class, pedido)).isEqualTo(1);
        assertThat(fisicaTotal(producto)).isEqualTo(fisicaAntes - 3);
    }

    @Test
    void un_reintento_simultaneo_con_la_misma_clave_no_crea_otro_intento() throws Exception {
        Long producto = idProducto("ACC-DUN-PUAS12");
        Long pedido = pedidos.crear(new PedidoRequest(List.of(new LineaPedidoRequest(producto, 2))), cliente()).id();
        UUID clave = UUID.randomUUID();

        List<Boolean> resultados = simultaneos(2, () -> pagos.crear(
                new PagoRequest(pedido, null, clave, RespuestaSimulada.APROBAR), cliente(), false));

        assertThat(resultados).containsOnly(true);
        assertThat(jdbc.queryForObject("select count(*) from intento_pago where idempotency_key = ?", Integer.class, clave))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from venta where pedido_id = ?", Integer.class, pedido)).isEqualTo(1);
    }

    /** Lanza la operación {@code veces} a la vez; true si terminó bien, false si respondió un error de negocio. */
    private static List<Boolean> simultaneos(int veces, java.util.concurrent.Callable<Object> operacion) throws Exception {
        CountDownLatch partida = new CountDownLatch(1);
        List<Future<Boolean>> futuros = new ArrayList<>();
        try (ExecutorService hilos = Executors.newFixedThreadPool(veces)) {
            for (int i = 0; i < veces; i++) {
                futuros.add(hilos.submit(() -> {
                    partida.await();
                    try {
                        operacion.call();
                        return true;
                    } catch (ErrorNegocio rechazo) {
                        return false;
                    }
                }));
            }
            partida.countDown();
        }
        List<Boolean> resultados = new ArrayList<>();
        for (Future<Boolean> futuro : futuros) {
            resultados.add(futuro.get());
        }
        return resultados;
    }

    private int fisicaTotal(Long producto) {
        return jdbc.queryForObject("select sum(cantidad_fisica) from inventario where producto_id = ?", Integer.class, producto);
    }

    private Long idProducto(String sku) {
        return jdbc.queryForObject("select producto_id from producto where sku = ?", Long.class, sku);
    }

    private Long cliente() {
        return jdbc.queryForObject("select usuario_id from usuario where email = 'cliente@nexusstock.test'", Long.class);
    }
}
