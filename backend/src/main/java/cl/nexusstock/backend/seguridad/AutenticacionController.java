package cl.nexusstock.backend.seguridad;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import cl.nexusstock.backend.seguridad.AutenticacionService.ResultadoIngreso;
import cl.nexusstock.backend.seguridad.AutenticacionService.SesionEmitida;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

/**
 * Inicio de sesión, renovación y cierre de sesión (HU-01).
 *
 * <p>El token de acceso va en el cuerpo de la respuesta (el frontend lo guarda en memoria).
 * El token de renovación va en una cookie HttpOnly que JavaScript no puede leer.
 */
@RestController
@RequestMapping("/api/auth")
@Tag(name = "Autenticación", description = "Inicio de sesión, renovación del token y cierre de sesión (HU-01).")
public class AutenticacionController {

    static final String COOKIE_RENOVACION = "nexus_renovacion";
    private static final String RUTA_COOKIE = "/api/auth";
    private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.of("America/Santiago"));

    private final AutenticacionService autenticacion;
    private final SeguridadPropiedades propiedades;
    private final Clock reloj;

    public AutenticacionController(AutenticacionService autenticacion, SeguridadPropiedades propiedades, Clock reloj) {
        this.autenticacion = autenticacion;
        this.propiedades = propiedades;
        this.reloj = reloj;
    }

    @Operation(summary = "Iniciar sesión",
            description = "Devuelve el token de acceso (15 min) y deja el token de renovación en la cookie HttpOnly "
                    + "nexus_renovacion. Tras 5 intentos fallidos la cuenta se bloquea 15 minutos.")
    @SecurityRequirements
    @ApiResponse(responseCode = "200", description = "Sesión iniciada",
            content = @Content(schema = @Schema(implementation = SesionResponse.class)))
    @ApiResponse(responseCode = "400", description = "Email o contraseña con formato inválido", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "401", description = "Credenciales inválidas (mismo mensaje si el email no existe)", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "423", description = "Cuenta bloqueada temporalmente", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/login")
    public ResponseEntity<?> iniciarSesion(@Valid @RequestBody LoginRequest solicitud, HttpServletRequest peticion) {
        ResultadoIngreso resultado = autenticacion.iniciarSesion(
                solicitud.email(), solicitud.contrasena(), peticion.getRemoteAddr());

        return switch (resultado) {
            case ResultadoIngreso.Exitoso exitoso -> respuestaConSesion(exitoso.sesion());
            case ResultadoIngreso.CredencialesInvalidas ignorado -> problema(HttpStatus.UNAUTHORIZED,
                    "Credenciales inválidas", "El email o la contraseña no son correctos.", "credenciales-invalidas");
            case ResultadoIngreso.CuentaBloqueada bloqueada -> problema(HttpStatus.LOCKED,
                    "Cuenta bloqueada temporalmente",
                    "Demasiados intentos fallidos. Podrás intentarlo de nuevo a las "
                            + HORA.format(bloqueada.hasta()) + ".",
                    "cuenta-bloqueada");
        };
    }

    @Operation(summary = "Renovar el token de acceso",
            description = "Usa la cookie nexus_renovacion y la rota (un solo uso). Reutilizar una cookie ya usada "
                    + "revoca toda la sesión. No extiende el turno de 8 horas.")
    @SecurityRequirements
    @ApiResponse(responseCode = "200", description = "Nuevo token de acceso",
            content = @Content(schema = @Schema(implementation = SesionResponse.class)))
    @ApiResponse(responseCode = "401", description = "Sesión vencida, revocada o sin cookie", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/renovar")
    public ResponseEntity<?> renovar(@CookieValue(name = COOKIE_RENOVACION, required = false) String token,
            HttpServletRequest peticion) {
        return autenticacion.renovar(token, peticion.getRemoteAddr())
                .<ResponseEntity<?>>map(this::respuestaConSesion)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .header(HttpHeaders.SET_COOKIE, cookieBorrada().toString())
                        .body(cuerpoProblema(HttpStatus.UNAUTHORIZED, "Sesión vencida",
                                "Tu sesión terminó. Inicia sesión de nuevo.", "sesion-vencida")));
    }

    @Operation(summary = "Cerrar sesión", description = "Revoca la sesión de la cookie y la borra del navegador.")
    @SecurityRequirements
    @ApiResponse(responseCode = "204", description = "Sesión cerrada")
    @PostMapping("/cerrar-sesion")
    public ResponseEntity<Void> cerrarSesion(@CookieValue(name = COOKIE_RENOVACION, required = false) String token,
            HttpServletRequest peticion) {
        autenticacion.cerrarSesion(token, peticion.getRemoteAddr());
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookieBorrada().toString()).build();
    }

    /** Datos del usuario dueño del token de acceso. */
    @Operation(summary = "Usuario de la sesión actual")
    @GetMapping("/yo")
    public UsuarioResponse usuarioActual(@AuthenticationPrincipal Jwt token) {
        return UsuarioResponse.desde(token);
    }

    private ResponseEntity<SesionResponse> respuestaConSesion(SesionEmitida sesion) {
        Duration vigenciaCookie = Duration.between(reloj.instant(), sesion.renovacionExpiraEn());
        ResponseCookie cookie = ResponseCookie.from(COOKIE_RENOVACION, sesion.tokenRenovacion())
                .httpOnly(true)
                .secure(propiedades.cookieSegura())
                .sameSite("Strict")
                .path(RUTA_COOKIE)
                .maxAge(vigenciaCookie)
                .build();
        long segundos = propiedades.duracionAcceso().toSeconds();
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new SesionResponse(sesion.acceso().valor(), "Bearer", segundos, sesion.usuario()));
    }

    private ResponseCookie cookieBorrada() {
        return ResponseCookie.from(COOKIE_RENOVACION, "")
                .httpOnly(true)
                .secure(propiedades.cookieSegura())
                .sameSite("Strict")
                .path(RUTA_COOKIE)
                .maxAge(0)
                .build();
    }

    private static ResponseEntity<ProblemDetail> problema(HttpStatus estado, String titulo, String detalle, String tipo) {
        return ResponseEntity.status(estado).body(cuerpoProblema(estado, titulo, detalle, tipo));
    }

    private static ProblemDetail cuerpoProblema(HttpStatus estado, String titulo, String detalle, String tipo) {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(estado, detalle);
        problema.setTitle(titulo);
        problema.setType(URI.create("https://nexusstock.cl/problemas/" + tipo));
        return problema;
    }
}
