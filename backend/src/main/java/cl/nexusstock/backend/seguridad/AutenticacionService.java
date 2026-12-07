package cl.nexusstock.backend.seguridad;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cl.nexusstock.backend.auditoria.AuditoriaService;

/**
 * Reglas de inicio de sesión, renovación y cierre de sesión (HU-01, informe 14.1 y 14.2).
 *
 * <p>Los métodos devuelven un resultado en vez de lanzar excepciones para que los
 * intentos fallidos y su auditoría queden guardados aunque la respuesta sea un error.
 */
@Service
public class AutenticacionService {

    /**
     * Hash BCrypt (costo 12) usado cuando el email no existe: así la respuesta tarda lo mismo
     * y no se puede averiguar qué emails están registrados midiendo el tiempo.
     */
    private static final String HASH_FICTICIO =
            "{bcrypt}$2a$12$1T7cKRQExlrbpIJQ1WoBU.z26xfk02chD0CNKG1jQ6Wk9pV9D0432";
    private static final int BYTES_TOKEN_RENOVACION = 32;
    private static final String ENTIDAD = "usuario";

    private final UsuarioRepository usuarios;
    private final TokenRenovacionRepository tokens;
    private final TokenAccesoService tokenAcceso;
    private final PasswordEncoder codificadorContrasenas;
    private final AuditoriaService auditoria;
    private final SeguridadPropiedades propiedades;
    private final Clock reloj;
    private final SecureRandom aleatorio = new SecureRandom();

    public AutenticacionService(UsuarioRepository usuarios, TokenRenovacionRepository tokens,
            TokenAccesoService tokenAcceso, PasswordEncoder codificadorContrasenas, AuditoriaService auditoria,
            SeguridadPropiedades propiedades, Clock reloj) {
        this.usuarios = usuarios;
        this.tokens = tokens;
        this.tokenAcceso = tokenAcceso;
        this.codificadorContrasenas = codificadorContrasenas;
        this.auditoria = auditoria;
        this.propiedades = propiedades;
        this.reloj = reloj;
    }

    @Transactional
    public ResultadoIngreso iniciarSesion(String email, String contrasena, String ip) {
        Instant ahora = reloj.instant();
        Optional<Usuario> encontrado = usuarios.findByEmailIgnoreCase(email.trim());

        if (encontrado.isEmpty()) {
            codificadorContrasenas.matches(contrasena, HASH_FICTICIO);
            auditoria.registrar(null, "LOGIN_FALLIDO", ENTIDAD, email.trim().toLowerCase(),
                    Map.of("motivo", "email_no_registrado", "ip", ip));
            return new ResultadoIngreso.CredencialesInvalidas();
        }

        Usuario usuario = encontrado.get();
        String id = usuario.getId().toString();

        if (usuario.estaBloqueado(ahora)) {
            auditoria.registrar(usuario.getId(), "LOGIN_RECHAZADO_BLOQUEO", ENTIDAD, id, Map.of("ip", ip));
            return new ResultadoIngreso.CuentaBloqueada(usuario.getBloqueadoHasta());
        }

        if (!usuario.puedeIniciarSesion()) {
            codificadorContrasenas.matches(contrasena, HASH_FICTICIO);
            auditoria.registrar(usuario.getId(), "LOGIN_FALLIDO", ENTIDAD, id,
                    Map.of("motivo", "cuenta_inactiva_o_sin_contrasena", "ip", ip));
            return new ResultadoIngreso.CredencialesInvalidas();
        }

        if (!codificadorContrasenas.matches(contrasena, usuario.getPasswordHash())) {
            boolean bloqueada = usuario.registrarIntentoFallido(
                    propiedades.maxIntentos(), propiedades.duracionBloqueo(), ahora);
            if (bloqueada) {
                auditoria.registrar(usuario.getId(), "CUENTA_BLOQUEADA", ENTIDAD, id,
                        Map.of("hasta", usuario.getBloqueadoHasta().toString(), "ip", ip));
                return new ResultadoIngreso.CuentaBloqueada(usuario.getBloqueadoHasta());
            }
            auditoria.registrar(usuario.getId(), "LOGIN_FALLIDO", ENTIDAD, id,
                    Map.of("motivo", "contrasena_incorrecta", "ip", ip));
            return new ResultadoIngreso.CredencialesInvalidas();
        }

        usuario.registrarIngresoExitoso();
        auditoria.registrar(usuario.getId(), "LOGIN_EXITOSO", ENTIDAD, id, Map.of("ip", ip));
        Instant finDelTurno = ahora.plus(propiedades.duracionRenovacion());
        return new ResultadoIngreso.Exitoso(emitirSesion(usuario, UUID.randomUUID(), finDelTurno, ahora));
    }

    /**
     * Cambia un token de renovación por uno nuevo (rotación) y entrega un token de acceso nuevo.
     * El token nuevo vence cuando vencía la sesión original: renovar no alarga el turno.
     * Si se presenta un token ya usado, se asume robo y se revoca toda la sesión.
     */
    @Transactional
    public Optional<SesionEmitida> renovar(String tokenRenovacion, String ip) {
        if (tokenRenovacion == null || tokenRenovacion.isBlank()) {
            return Optional.empty();
        }
        Instant ahora = reloj.instant();
        Optional<TokenRenovacion> encontrado = tokens.findByTokenHash(hash(tokenRenovacion));
        if (encontrado.isEmpty()) {
            return Optional.empty();
        }

        TokenRenovacion token = encontrado.get();
        Usuario usuario = token.getUsuario();
        if (token.estaRevocado() || token.estaVencido(ahora)) {
            return Optional.empty();
        }
        if (token.fueUsado() || tokens.marcarUsado(token.getId(), ahora) == 0) {
            tokens.revocarFamilia(token.getFamilia(), ahora);
            auditoria.registrar(usuario.getId(), "TOKEN_REUTILIZADO", ENTIDAD, usuario.getId().toString(),
                    Map.of("familia", token.getFamilia().toString(), "ip", ip));
            return Optional.empty();
        }
        if (!usuario.puedeIniciarSesion()) {
            tokens.revocarFamilia(token.getFamilia(), ahora);
            return Optional.empty();
        }
        return Optional.of(emitirSesion(usuario, token.getFamilia(), token.getExpiraEn(), ahora));
    }

    /** Revoca la sesión completa a la que pertenece el token (todas sus rotaciones). */
    @Transactional
    public void cerrarSesion(String tokenRenovacion, String ip) {
        if (tokenRenovacion == null || tokenRenovacion.isBlank()) {
            return;
        }
        tokens.findByTokenHash(hash(tokenRenovacion)).ifPresent(token -> {
            int revocados = tokens.revocarFamilia(token.getFamilia(), reloj.instant());
            if (revocados > 0) {
                Long usuarioId = token.getUsuario().getId();
                auditoria.registrar(usuarioId, "LOGOUT", ENTIDAD, usuarioId.toString(), Map.of("ip", ip));
            }
        });
    }

    private SesionEmitida emitirSesion(Usuario usuario, UUID familia, Instant finDelTurno, Instant ahora) {
        byte[] bytes = new byte[BYTES_TOKEN_RENOVACION];
        aleatorio.nextBytes(bytes);
        String tokenRenovacion = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        tokens.save(new TokenRenovacion(usuario, familia, hash(tokenRenovacion), ahora, finDelTurno));
        return new SesionEmitida(tokenAcceso.emitir(usuario, ahora), tokenRenovacion, finDelTurno,
                UsuarioResponse.desde(usuario));
    }

    /** SHA-256 en hexadecimal: en la base de datos nunca se guarda el token real. */
    static String hash(String valor) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(valor.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }

    /** Resultado de un intento de inicio de sesión. */
    public sealed interface ResultadoIngreso {
        record Exitoso(SesionEmitida sesion) implements ResultadoIngreso {
        }

        record CredencialesInvalidas() implements ResultadoIngreso {
        }

        record CuentaBloqueada(Instant hasta) implements ResultadoIngreso {
        }
    }

    /** Tokens entregados al iniciar sesión o renovar. */
    public record SesionEmitida(TokenAccesoService.TokenAcceso acceso, String tokenRenovacion,
            Instant renovacionExpiraEn, UsuarioResponse usuario) {
    }
}
