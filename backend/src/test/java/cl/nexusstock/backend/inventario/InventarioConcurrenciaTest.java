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
 * Operaciones simultáneas o fallidas con transacciones reales (informe, sección 10.3): nunca se saca más
 * de lo que hay, una transferencia no se recibe dos veces y un envío fallido no deja nada a medias.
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
    private TransferenciaService transferencias;

    @Autowired
    private JdbcTemplate jdbc;

    /** HU-04: si un producto ya no alcanza al enviar, la transferencia sigue preparada y no se mueve nada. */
    @Test
    void un_envio_que_falla_no_deja_nada_a_medias() {
        Long bodega = idUbicacion("Bodega Central");
        Long slinky = idProducto("ACC-ERN-SLINKY");
        Long puas = idProducto("ACC-DUN-PUAS12");
        int slinkyAntes = fisica(slinky, bodega);
        Long id = transferencias.crear(new TransferenciaDtos.TransferenciaRequest(bodega, idUbicacion("Tienda Central"),
                List.of(new TransferenciaDtos.LineaRequest(slinky, 5, null),
                        new TransferenciaDtos.LineaRequest(puas, 60, null))), bodeguero()).id();
        jdbc.update("update inventario set cantidad_fisica = 59 where producto_id = ? and ubicacion_id = ?", puas, bodega);

        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> transferencias.enviar(id, bodeguero())))
                .isInstanceOf(ErrorNegocio.class);

        assertThat(jdbc.queryForObject("select estado from transferencia where transferencia_id = ?", String.class, id))
                .isEqualTo("PREPARADA");
        assertThat(fisica(slinky, bodega)).isEqualTo(slinkyAntes);
        assertThat(jdbc.queryForObject("select count(*) from movimiento_inventario where referencia = ?", Integer.class,
                TransferenciaService.codigo(id))).isZero();
    }

    /** HU-04: dos personas confirman la misma llegada a la vez; el stock entra una sola vez. */
    @Test
    void dos_recepciones_simultaneas_solo_suman_una_vez() throws Exception {
        Long bodega = idUbicacion("Bodega Central");
        Long tienda = idUbicacion("Tienda Central");
        Long cuerdas = idProducto("ACC-DAD-EXL110");
        int tiendaAntes = fisica(cuerdas, tienda);
        Long id = transferencias.crear(new TransferenciaDtos.TransferenciaRequest(bodega, tienda,
                List.of(new TransferenciaDtos.LineaRequest(cuerdas, 20, null))), bodeguero()).id();
        transferencias.enviar(id, bodeguero());

        CountDownLatch partida = new CountDownLatch(1);
        List<Future<Boolean>> resultados = new ArrayList<>();
        try (ExecutorService hilos = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 2; i++) {
                resultados.add(hilos.submit(() -> {
                    partida.await();
                    try {
                        transferencias.recibir(id, bodeguero());
                        return true;
                    } catch (ErrorNegocio yaRecibida) {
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
        assertThat(aplicadas).isEqualTo(1);
        assertThat(fisica(cuerdas, tienda)).isEqualTo(tiendaAntes + 20);
    }

    private Long idProducto(String sku) {
        return jdbc.queryForObject("select producto_id from producto where sku = ?", Long.class, sku);
    }

    private Long idUbicacion(String nombre) {
        return jdbc.queryForObject("select ubicacion_id from ubicacion where nombre = ?", Long.class, nombre);
    }

    private Long bodeguero() {
        return jdbc.queryForObject("select usuario_id from usuario where email = 'bodega@nexusstock.test'", Long.class);
    }

    private int fisica(Long producto, Long ubicacion) {
        return jdbc.queryForObject("select cantidad_fisica from inventario where producto_id = ? and ubicacion_id = ?",
                Integer.class, producto, ubicacion);
    }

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
