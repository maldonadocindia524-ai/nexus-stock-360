package cl.nexusstock.backend.comun;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;

import cl.nexusstock.backend.TestcontainersConfiguration;

/**
 * Criterios de HE-03: el contrato OpenAPI describe todos los endpoints, se lee sin iniciar sesión
 * (perfil dev) y declara qué operaciones piden el token de acceso.
 * Además deja una copia en {@code target/openapi.json} para versionarla en la documentación.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class DocumentacionApiTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void el_contrato_se_publica_sin_iniciar_sesion_y_cubre_todos_los_endpoints() throws Exception {
        String contrato = leerContrato();

        Map<String, Object> rutas = JsonPath.read(contrato, "$.paths");
        assertThat(rutas).containsKeys(
                "/api/estado",
                "/api/auth/login", "/api/auth/renovar", "/api/auth/cerrar-sesion", "/api/auth/yo",
                "/api/usuarios",
                "/api/productos", "/api/productos/{id}", "/api/productos/{id}/desactivar", "/api/productos/{id}/activar",
                "/api/categorias", "/api/marcas");
        assertThat((String) JsonPath.read(contrato, "$.info.title")).contains("NEXUS STOCK 360");

        Files.writeString(Path.of("target", "openapi.json"), contrato, StandardCharsets.UTF_8);
    }

    @Test
    void el_token_de_acceso_es_obligatorio_salvo_en_los_endpoints_publicos() throws Exception {
        String contrato = leerContrato();

        assertThat((String) JsonPath.read(contrato, "$.components.securitySchemes.tokenAcceso.scheme")).isEqualTo("bearer");
        assertThat((List<?>) JsonPath.read(contrato, "$.security")).hasSize(1);
        // Públicos: lista de seguridad vacía, que anula la global.
        assertThat((List<?>) JsonPath.read(contrato, "$.paths['/api/auth/login'].post.security")).isEmpty();
        assertThat((List<?>) JsonPath.read(contrato, "$.paths['/api/estado'].get.security")).isEmpty();
        // Protegidos: heredan la seguridad global (no declaran una propia).
        assertThat((Map<String, Object>) JsonPath.read(contrato, "$.paths['/api/productos'].post")).doesNotContainKey("security");
        Map<String, Object> respuestasCrear = JsonPath.read(contrato, "$.paths['/api/productos'].post.responses");
        assertThat(respuestasCrear).containsKeys("201", "400", "401", "403", "409", "422");
        Map<String, Object> respuestasLogin = JsonPath.read(contrato, "$.paths['/api/auth/login'].post.responses");
        assertThat(respuestasLogin).doesNotContainKey("403");
    }

    @Test
    void la_respuesta_del_inicio_de_sesion_y_sus_errores_estan_documentados() throws Exception {
        String contrato = leerContrato();

        Map<String, Object> respuestas = JsonPath.read(contrato, "$.paths['/api/auth/login'].post.responses");
        assertThat(respuestas).containsKeys("200", "400", "401", "423");
        assertThat((String) JsonPath.read(contrato,
                "$.paths['/api/auth/login'].post.responses['200'].content['*/*'].schema.$ref")).endsWith("/SesionResponse");
        assertThat((String) JsonPath.read(contrato,
                "$.paths['/api/auth/login'].post.responses['401'].content['application/problem+json'].schema.$ref"))
                .endsWith("/ProblemDetail");
        assertThat((Map<String, Object>) JsonPath.read(contrato, "$.components.schemas.ProblemDetail.properties"))
                .containsKeys("title", "status", "detail", "errores");
    }

    @Test
    void swagger_ui_esta_disponible_en_desarrollo() throws Exception {
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }

    private String leerContrato() throws Exception {
        return mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
