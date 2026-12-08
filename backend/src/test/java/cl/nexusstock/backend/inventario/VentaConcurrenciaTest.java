package cl.nexusstock.backend.inventario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import cl.nexusstock.backend.TestcontainersConfiguration;
import cl.nexusstock.backend.comun.ErrorNegocio;
import cl.nexusstock.backend.inventario.PedidoDtos.LineaPedidoRequest;
import cl.nexusstock.backend.inventario.PedidoDtos.PedidoRequest;
import cl.nexusstock.backend.inventario.VentaDtos.LineaVentaRequest;
import cl.nexusstock.backend.inventario.VentaDtos.VentaRequest;

/**
 * Ventas presenciales con transacciones reales (HU-09): el POS y la tienda web compiten por la misma
 * última unidad y solo uno la obtiene; una venta que no alcanza no deja nada apartado.
 */
@SpringBootTest(properties = {"nexus.prueba.contexto=concurrencia-ventas", "nexus.reservas.liberacion-automatica=false"})
@Import(TestcontainersConfiguration.class)
class VentaConcurrenciaTest {

    @Autowired
    private VentaService ventas;

    @Autowired
    private PedidoService pedidos;

    @Autowired
    private JdbcTemplate jdbc;

    private final List<Long> ventasCreadas = new ArrayList<>();
    private final List<Long> pedidosCreados = new ArrayList<>();

    /** Devuelve lo apartado: cada prueba empieza con la última Gibson disponible. */
    @AfterEach
    void devolverStock() {
        for (Long venta : ventasCreadas) {
            ventas.anular(venta, usuario("vendedor@nexusstock.test"));
        }
        for (Long pedido : pedidosCreados) {
            pedidos.cancelar(pedido, usuario("cliente@nexusstock.test"));
        }
    }

    @Test
    void el_pos_y_la_web_van_por_la_ultima_guitarra_y_solo_uno_la_obtiene() throws Exception {
        Long gibson = idProducto("GUI-GIB-LP");
        CountDownLatch partida = new CountDownLatch(1);
        List<Future<Boolean>> resultados = new ArrayList<>();
        try (ExecutorService hilos = Executors.newFixedThreadPool(2)) {
            resultados.add(hilos.submit(intento(partida, () -> ventasCreadas.add(ventas.crear(new VentaRequest(pos(),
                    List.of(new LineaVentaRequest(gibson, null, List.of("224530118")))), usuario("vendedor@nexusstock.test")).id()))));
            resultados.add(hilos.submit(intento(partida, () -> pedidosCreados.add(pedidos.crear(
                    new PedidoRequest(List.of(new LineaPedidoRequest(gibson, 1))), usuario("cliente@nexusstock.test")).id()))));
            partida.countDown();
        }

        assertThat(List.of(resultados.get(0).get(), resultados.get(1).get())).containsExactlyInAnyOrder(true, false);
        assertThat(jdbc.queryForObject("select cantidad_reservada from inventario where producto_id = ?", Integer.class, gibson))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select estado from unidad_serializada where numero_serie = '224530118'", String.class))
                .isEqualTo("RESERVADA");
    }

    @Test
    void si_un_producto_no_alcanza_la_venta_no_aparta_nada() {
        long ventasAntes = jdbc.queryForObject("select count(*) from venta", Long.class);
        Long c40 = idProducto("GUI-YAM-C40");

        assertThatThrownBy(() -> ventas.crear(new VentaRequest(pos(), List.of(
                new LineaVentaRequest(c40, 1, null), new LineaVentaRequest(idProducto("AMP-MAR-MG30"), 50, null))),
                usuario("vendedor@nexusstock.test")))
                .isInstanceOf(ErrorNegocio.class);

        assertThat(jdbc.queryForObject("select count(*) from venta", Long.class)).isEqualTo(ventasAntes);
        assertThat(jdbc.queryForObject("""
                select cantidad_reservada from inventario i join ubicacion u on u.ubicacion_id = i.ubicacion_id
                 where i.producto_id = ? and u.nombre = 'Tienda Central'
                """, Integer.class, c40)).isZero();
    }

    /** true si la operación terminó bien, false si respondió un error de negocio. */
    private static Callable<Boolean> intento(CountDownLatch partida, Callable<Object> operacion) {
        return () -> {
            partida.await();
            try {
                operacion.call();
                return true;
            } catch (ErrorNegocio rechazo) {
                return false;
            }
        };
    }

    private Long pos() {
        return jdbc.queryForObject("select dispositivo_id from dispositivo_pos where nombre = 'POS-01 Mesón principal'", Long.class);
    }

    private Long idProducto(String sku) {
        return jdbc.queryForObject("select producto_id from producto where sku = ?", Long.class, sku);
    }

    private Long usuario(String email) {
        return jdbc.queryForObject("select usuario_id from usuario where email = ?", Long.class, email);
    }
}
