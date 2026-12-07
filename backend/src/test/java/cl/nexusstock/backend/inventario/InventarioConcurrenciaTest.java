package cl.nexusstock.backend.inventario;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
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
import cl.nexusstock.backend.inventario.InventarioDtos.MovimientoRequest;
import cl.nexusstock.backend.inventario.InventarioDtos.TipoMovimientoManual;

/**
 * Salidas simultáneas sobre el mismo saldo (informe, sección 10.3): nunca se saca más de lo que hay.
 *
 * <p>Las transacciones se confirman de verdad (no se revierten), por eso esta clase usa su propio
 * contexto y su propio PostgreSQL: la propiedad distinta evita compartirlo con las demás pruebas.
 */
@SpringBootTest(properties = "nexus.prueba.contexto=concurrencia-inventario")
@Import(TestcontainersConfiguration.class)
class InventarioConcurrenciaTest {

    private static final int SOLICITUDES = 10;

    @Autowired
    private InventarioService inventario;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void diez_salidas_simultaneas_sobre_seis_unidades_solo_aplican_seis() throws Exception {
        Long producto = jdbc.queryForObject("select producto_id from producto where sku = 'GUI-YAM-C40'", Long.class);
        Long tienda = jdbc.queryForObject("select ubicacion_id from ubicacion where nombre = 'Tienda Central'", Long.class);
        Long bodeguero = jdbc.queryForObject("select usuario_id from usuario where email = 'bodega@nexusstock.test'", Long.class);
        int inicial = jdbc.queryForObject("select cantidad_fisica from inventario where producto_id = ? and ubicacion_id = ?",
                Integer.class, producto, tienda);
        assertThat(inicial).isEqualTo(6);

        MovimientoRequest salida = new MovimientoRequest(TipoMovimientoManual.SALIDA, producto, tienda, 1, null,
                "Prueba de concurrencia", null);
        CountDownLatch partida = new CountDownLatch(1);
        List<Future<Boolean>> resultados = new ArrayList<>();
        try (ExecutorService hilos = Executors.newFixedThreadPool(SOLICITUDES)) {
            for (int i = 0; i < SOLICITUDES; i++) {
                resultados.add(hilos.submit(() -> {
                    partida.await();
                    try {
                        inventario.registrar(salida, bodeguero, false);
                        return true;
                    } catch (ErrorNegocio stockInsuficiente) {
                        return false;
                    }
                }));
            }
            partida.countDown();
        }

        long aplicadas = 0;
        for (Future<Boolean> resultado : resultados) {
            if (resultado.get()) {
                aplicadas++;
            }
        }
        assertThat(aplicadas).isEqualTo(6);
        assertThat(jdbc.queryForObject("select cantidad_fisica from inventario where producto_id = ? and ubicacion_id = ?",
                Integer.class, producto, tienda)).isZero();
        assertThat(jdbc.queryForObject("""
                select count(*) from movimiento_inventario
                 where producto_id = ? and ubicacion_id = ? and motivo = 'Prueba de concurrencia'
                """, Integer.class, producto, tienda)).isEqualTo(6);
    }
}
