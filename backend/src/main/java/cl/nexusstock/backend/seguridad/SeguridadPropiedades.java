package cl.nexusstock.backend.seguridad;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Parámetros de autenticación (prefijo {@code nexus.seguridad}).
 *
 * @param jwtSecreto         clave para firmar los tokens de acceso (HS256); mínimo 32 bytes. Se lee de
 *                           la variable de entorno {@code JWT_SECRETO}, nunca se escribe en el código
 * @param duracionAcceso     vigencia del token de acceso (informe: 15 minutos)
 * @param duracionRenovacion vigencia máxima de una sesión renovable (un turno de trabajo)
 * @param maxIntentos        intentos fallidos seguidos antes de bloquear la cuenta
 * @param duracionBloqueo    tiempo que la cuenta queda bloqueada
 * @param cookieSegura       envía la cookie de renovación solo por HTTPS (en localhost los navegadores la aceptan)
 */
@ConfigurationProperties(prefix = "nexus.seguridad")
public record SeguridadPropiedades(
        String jwtSecreto,
        Duration duracionAcceso,
        Duration duracionRenovacion,
        int maxIntentos,
        Duration duracionBloqueo,
        boolean cookieSegura) {

    private static final int LARGO_MINIMO_SECRETO = 32;

    public SeguridadPropiedades {
        if (jwtSecreto == null || jwtSecreto.getBytes(StandardCharsets.UTF_8).length < LARGO_MINIMO_SECRETO) {
            throw new IllegalStateException(
                    "Falta la variable JWT_SECRETO o tiene menos de " + LARGO_MINIMO_SECRETO + " caracteres.");
        }
        if (maxIntentos < 1) {
            throw new IllegalStateException("nexus.seguridad.max-intentos debe ser al menos 1.");
        }
    }
}
