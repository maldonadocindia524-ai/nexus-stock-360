package cl.nexusstock.backend.estado;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import cl.nexusstock.backend.seguridad.SeguridadConfig;

/** Prueba de la capa web sin base de datos real. */
@WebMvcTest(EstadoController.class)
@Import(SeguridadConfig.class) // /api/estado es público: no requiere iniciar sesión
class EstadoControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private JdbcTemplate jdbc;

    @Test
    void responde_estado_con_version_de_base_de_datos() throws Exception {
        given(jdbc.queryForObject(anyString(), eq(String.class))).willReturn("17.12");

        mockMvc.perform(get("/api/estado"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sistema").value("NEXUS STOCK 360"))
                .andExpect(jsonPath("$.api").value("ok"))
                .andExpect(jsonPath("$.baseDatos").value("PostgreSQL 17.12"))
                .andExpect(jsonPath("$.horaServidor").exists());
    }
}
