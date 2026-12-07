package cl.nexusstock.backend.comun;

import java.util.Map;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.servers.Server;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;

/**
 * Contrato OpenAPI de la API (HE-03). Con el perfil dev se publica en {@code /v3/api-docs}
 * y se puede probar en {@code /swagger-ui.html}; en producción está apagado.
 *
 * <p>Todas las operaciones piden el token de acceso (Bearer JWT), salvo las marcadas con
 * {@code @SecurityRequirements} vacío: inicio de sesión, renovación, cierre de sesión y estado.
 */
@Configuration
@OpenAPIDefinition(
        info = @Info(
                title = "NEXUS STOCK 360 — API",
                version = "0.2.0",
                description = """
                        API de inventario y ventas de la tienda de instrumentos musicales.

                        **Cómo probar:** ejecuta `POST /api/auth/login` con una cuenta de demostración \
                        (por ejemplo admin@nexusstock.test / Nexus2026!), copia `tokenAcceso` y pégalo en **Authorize**.

                        **Errores:** siempre en formato RFC 9457 (`application/problem+json`) con `title`, `status` y `detail`; \
                        los errores de validación (400) traen además `errores` con el mensaje de cada campo."""),
        servers = @Server(url = "/", description = "Mismo origen (el frontend reenvía /api al backend)"),
        security = @SecurityRequirement(name = DocumentacionApiConfig.ESQUEMA_TOKEN))
@SecurityScheme(
        name = DocumentacionApiConfig.ESQUEMA_TOKEN,
        type = SecuritySchemeType.HTTP,
        scheme = "bearer",
        bearerFormat = "JWT",
        description = "Token de acceso de POST /api/auth/login (vence a los 15 minutos).")
public class DocumentacionApiConfig {

    public static final String ESQUEMA_TOKEN = "tokenAcceso";

    private static final String PROBLEMA = "application/problem+json";
    private static final String REF_PROBLEMA = "#/components/schemas/ProblemDetail";

    /**
     * Completa el contrato con lo que las anotaciones no expresan:
     * <ul>
     *   <li>el esquema RFC 9457 de los errores, asignado a toda respuesta application/problem+json;</li>
     *   <li>401 (sin token o vencido) y 403 (rol sin permiso) en cada operación protegida,
     *       es decir, las que no declaran una seguridad propia.</li>
     * </ul>
     */
    @Bean
    OpenApiCustomizer erroresDocumentados() {
        return contrato -> {
            contrato.getComponents().addSchemas("ProblemDetail", esquemaProblema());
            contrato.getPaths().values().forEach(ruta -> ruta.readOperations().forEach(operacion -> {
                if (operacion.getSecurity() == null) {
                    operacion.getResponses().putIfAbsent("401", problema("Sin token de acceso o token vencido"));
                    operacion.getResponses().putIfAbsent("403", problema("El rol no tiene permiso"));
                }
                operacion.getResponses().values().stream()
                        .filter(respuesta -> respuesta.getContent() != null && respuesta.getContent().containsKey(PROBLEMA))
                        .forEach(respuesta -> respuesta.getContent().get(PROBLEMA).setSchema(new Schema<>().$ref(REF_PROBLEMA)));
            }));
        };
    }

    private static ApiResponse problema(String descripcion) {
        return new ApiResponse().description(descripcion)
                .content(new Content().addMediaType(PROBLEMA, new MediaType().schema(new Schema<>().$ref(REF_PROBLEMA))));
    }

    @SuppressWarnings("rawtypes")
    private static Schema esquemaProblema() {
        return new ObjectSchema()
                .description("Error en formato RFC 9457")
                .addProperty("type", new StringSchema().description("URI del tipo de error (about:blank si no hay uno propio)"))
                .addProperty("title", new StringSchema().description("Resumen del error, por ejemplo «Sin permiso»"))
                .addProperty("status", new IntegerSchema().description("Código HTTP"))
                .addProperty("detail", new StringSchema().description("Mensaje para mostrar al usuario"))
                .addProperty("instance", new StringSchema().description("Ruta que produjo el error"))
                .addProperty("errores", new ObjectSchema()
                        .description("Solo en errores de validación (400): mensaje por campo")
                        .additionalProperties(new StringSchema())
                        .example(Map.of("sku", "El SKU debe tener entre 3 y 40 letras, números o guiones.")));
    }
}
