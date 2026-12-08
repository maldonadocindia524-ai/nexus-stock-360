package cl.nexusstock.backend.inventario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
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
import cl.nexusstock.backend.inventario.PedidoDtos.LineaPedidoRequest;
import cl.nexusstock.backend.inventario.PedidoDtos.PedidoRequest;

/**
 * Reservas simultáneas con transacciones reales (HU-05; informe 10.3 y caso de prueba «dos sesiones
 * intentan reservar la última unidad: solo una obtiene la reserva»).
 *
 * <p>Usa su propio contexto y su propio PostgreSQL porque confirma de verdad las transacciones. La
 * liberación automática se apaga para que solo actúen las llamadas de cada prueba.
 */
@SpringBootTest(properties = {"nexus.prueba.contexto=concurrencia-reservas", "nexus.reservas.liberacion-automatica=false"})
@Import(TestcontainersConfiguration.class)
class ReservaConcurrenciaTest {

    @Autowired
    private PedidoService pedidos;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void dos_compras_simultaneas_de_la_ultima_guitarra_solo_una_la_reserva() throws Exception {
        Long gibson = idProducto("GUI-GIB-LP");

        long reservadas = simultaneas(2, () -> pedidos.crear(pedido(gibson, 1), cliente()));

        assertThat(reservadas).isEqualTo(1);
        assertThat(jdbc.queryForObject("select estado from unidad_serializada where numero_serie = '224530118'", String.class))
                .isEqualTo("RESERVADA");
        assertThat(jdbc.queryForObject("select sum(cantidad_reservada) from inventario where producto_id = ?",
                Integer.class, gibson)).isEqualTo(1);
    }

    @Test
    void veinte_compras_simultaneas_sobre_ocho_unidades_solo_reservan_ocho() throws Exception {
        Long teclado = idProducto("TEC-YAM-PSR");
        int disponibles = jdbc.queryForObject(
                "select sum(cantidad_fisica - cantidad_reservada) from inventario where producto_id = ?", Integer.class, teclado);
        assertThat(disponibles).isEqualTo(8); // 5 en bodega y 3 en tienda

        long reservadas = simultaneas(20, () -> pedidos.crear(pedido(teclado, 1), cliente()));

        assertThat(reservadas).isEqualTo(8);
        assertThat(jdbc.queryForList("select cantidad_fisica - cantidad_reservada from inventario where producto_id = ?",
                Integer.class, teclado)).containsOnly(0);
    }

    @Test
    void si_un_producto_no_alcanza_no_queda_nada_reservado() {
        Long cuerdas = idProducto("ACC-ERN-SLINKY");
        Long baquetas = idProducto("ACC-VIC-5A");
        int pedidosAntes = jdbc.queryForObject("select count(*) from pedido", Integer.class);

        Throwable error = catchThrowable(() -> pedidos.crear(new PedidoRequest(List.of(
                new LineaPedidoRequest(cuerdas, 2), new LineaPedidoRequest(baquetas, 99))), cliente()));

        assertThat(error).isInstanceOf(ErrorNegocio.class);
        assertThat(jdbc.queryForObject("select sum(cantidad_reservada) from inventario where producto_id = ?",
                Integer.class, cuerdas)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from pedido", Integer.class)).isEqualTo(pedidosAntes);
    }

    @Test
    void dos_liberaciones_simultaneas_de_una_reserva_vencida_la_liberan_una_vez() throws Exception {
        Long puas = idProducto("ACC-DUN-PUAS12");
        Long id = pedidos.crear(pedido(puas, 7), cliente()).id();
        jdbc.update("""
                update reserva_stock set creado_en = now() - interval '20 minutes', vence_en = now() - interval '1 minute'
                 where pedido_id = ?
                """, id);

        CountDownLatch partida = new CountDownLatch(1);
        List<Future<Integer>> resultados = new ArrayList<>();
        try (ExecutorService hilos = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 2; i++) {
                resultados.add(hilos.submit(() -> {
                    partida.await();
                    return pedidos.liberarVencidas();
                }));
            }
            partida.countDown();
        }
        int expirados = 0;
        for (Future<Integer> resultado : resultados) {
            expirados += resultado.get();
        }

        assertThat(expirados).isEqualTo(1);
        assertThat(jdbc.queryForObject("select sum(cantidad_reservada) from inventario where producto_id = ?",
                Integer.class, puas)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from auditoria where accion = 'PEDIDO_EXPIRADO' and entidad_id = ?",
                Integer.class, id.toString())).isEqualTo(1);
    }

    /** Lanza {@code cantidad} operaciones a la vez y cuenta cuántas lo lograron. */
    private static long simultaneas(int cantidad, Callable<Object> operacion) throws Exception {
        CountDownLatch partida = new CountDownLatch(1);
        List<Future<Boolean>> resultados = new ArrayList<>();
        try (ExecutorService hilos = Executors.newFixedThreadPool(cantidad)) {
            for (int i = 0; i < cantidad; i++) {
                resultados.add(hilos.submit(() -> {
                    partida.await();
                    try {
                        operacion.call();
                        return true;
                    } catch (ErrorNegocio sinStock) {
                        return false;
                    }
                }));
            }
            partida.countDown();
        }
        long logradas = 0;
        for (Future<Boolean> resultado : resultados) {
            if (resultado.get()) {
                logradas++;
            }
        }
        return logradas;
    }

    private static PedidoRequest pedido(Long productoId, int cantidad) {
        return new PedidoRequest(List.of(new LineaPedidoRequest(productoId, cantidad)));
    }

    private Long idProducto(String sku) {
        return jdbc.queryForObject("select producto_id from producto where sku = ?", Long.class, sku);
    }

    private Long cliente() {
        return jdbc.queryForObject("select usuario_id from usuario where email = 'cliente@nexusstock.test'", Long.class);
    }
}
