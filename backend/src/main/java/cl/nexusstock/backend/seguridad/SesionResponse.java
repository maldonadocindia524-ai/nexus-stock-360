package cl.nexusstock.backend.seguridad;

/**
 * Respuesta de inicio de sesión y de renovación.
 *
 * @param tokenAcceso      JWT para la cabecera {@code Authorization: Bearer ...}; guardar solo en memoria
 * @param tipo             siempre {@code Bearer}
 * @param expiraEnSegundos segundos hasta que el token de acceso vence
 * @param usuario          datos de la cuenta que inició sesión
 */
public record SesionResponse(String tokenAcceso, String tipo, long expiraEnSegundos, UsuarioResponse usuario) {
}
