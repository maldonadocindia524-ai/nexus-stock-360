package cl.nexusstock.backend.seguridad;

import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Datos públicos de una cuenta. Nunca incluye el hash de la contraseña.
 *
 * @param id     identificador del usuario
 * @param nombre nombre para mostrar
 * @param email  correo con el que inicia sesión
 * @param rol    perfil de acceso (ADMINISTRADOR, SUPERVISOR, VENDEDOR, BODEGUERO o CLIENTE)
 */
public record UsuarioResponse(Long id, String nombre, String email, String rol) {

    static UsuarioResponse desde(Usuario usuario) {
        return new UsuarioResponse(usuario.getId(), usuario.getNombre(), usuario.getEmail(),
                usuario.getRol().getNombre());
    }

    static UsuarioResponse desde(Jwt token) {
        return new UsuarioResponse(Long.valueOf(token.getSubject()),
                token.getClaimAsString(TokenAccesoService.CLAIM_NOMBRE),
                token.getClaimAsString(TokenAccesoService.CLAIM_EMAIL),
                token.getClaimAsString(TokenAccesoService.CLAIM_ROL));
    }
}
