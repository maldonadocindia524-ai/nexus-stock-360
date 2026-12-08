package cl.nexusstock.backend.seguridad;

import java.nio.charset.StandardCharsets;
import java.time.Clock;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;

/**
 * Seguridad de la API (HU-01, informe 14.1 y 14.2).
 *
 * <ul>
 *   <li>Sin sesión en el servidor: cada petición trae su token de acceso (JWT).</li>
 *   <li>Todo requiere autenticación salvo el estado del sistema y el inicio de sesión.</li>
 *   <li>Los permisos por rol se declaran en cada endpoint con {@code @PreAuthorize}.</li>
 *   <li>Los errores 401 y 403 se responden en formato RFC 9457 ({@code application/problem+json}).</li>
 * </ul>
 */
@Configuration
@EnableMethodSecurity
@EnableConfigurationProperties(SeguridadPropiedades.class)
public class SeguridadConfig {

    @Bean
    SecurityFilterChain cadenaDeSeguridad(HttpSecurity http) throws Exception {
        http
                // Sin cookies de sesión: la API se autentica con la cabecera Authorization, que un sitio
                // ajeno no puede enviar. La cookie de renovación es SameSite=Strict y solo va a /api/auth.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sesion -> sesion.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(rutas -> rutas
                        .requestMatchers(HttpMethod.GET, "/api/estado", "/actuator/health", "/actuator/info").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/renovar", "/api/auth/cerrar-sesion").permitAll()
                        .requestMatchers("/error").permitAll()
                        // Documentación de la API: solo existe con el perfil dev (springdoc.*.enabled).
                        .requestMatchers(HttpMethod.GET, "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**").permitAll()
                        // Escrituras del catálogo: el rol se revisa antes de leer los datos enviados
                        // (además del @PreAuthorize de cada endpoint).
                        .requestMatchers(HttpMethod.POST, "/api/productos/**", "/api/categorias", "/api/marcas").hasRole("ADMINISTRADOR")
                        .requestMatchers(HttpMethod.PUT, "/api/productos/**").hasRole("ADMINISTRADOR")
                        .requestMatchers(HttpMethod.POST, "/api/inventario/**").hasAnyRole("ADMINISTRADOR", "SUPERVISOR", "BODEGUERO")
                        // Transferencias: cualquier persona del personal confirma la llegada; el resto es de bodega.
                        .requestMatchers(HttpMethod.POST, "/api/transferencias/*/recibir")
                                .hasAnyRole("ADMINISTRADOR", "SUPERVISOR", "VENDEDOR", "BODEGUERO")
                        .requestMatchers(HttpMethod.POST, "/api/transferencias", "/api/transferencias/**")
                                .hasAnyRole("ADMINISTRADOR", "SUPERVISOR", "BODEGUERO")
                        // Pedidos web (HU-05): solo un cliente compra o cancela.
                        .requestMatchers(HttpMethod.POST, "/api/pedidos", "/api/pedidos/**").hasRole("CLIENTE")
                        // Venta presencial (HU-09): vende y anula quien atiende el mesón.
                        .requestMatchers(HttpMethod.POST, "/api/ventas", "/api/ventas/**").hasAnyRole("ADMINISTRADOR", "SUPERVISOR", "VENDEDOR")
                        .anyRequest().authenticated())
                .oauth2ResourceServer(servidor -> servidor
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(convertidorDeRoles()))
                        .authenticationEntryPoint(sinAutenticar()))
                .exceptionHandling(errores -> errores
                        .authenticationEntryPoint(sinAutenticar())
                        .accessDeniedHandler(sinPermiso()));
        return http.build();
    }

    /** BCrypt por defecto; el prefijo {bcrypt} del hash permite cambiar de algoritmo en el futuro. */
    @Bean
    PasswordEncoder codificadorContrasenas() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    JwtEncoder codificadorJwt(SeguridadPropiedades propiedades) {
        return NimbusJwtEncoder.withSecretKey(clave(propiedades)).algorithm(MacAlgorithm.HS256).build();
    }

    @Bean
    JwtDecoder decodificadorJwt(SeguridadPropiedades propiedades) {
        NimbusJwtDecoder decodificador = NimbusJwtDecoder.withSecretKey(clave(propiedades))
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
        decodificador.setJwtValidator(JwtValidators.createDefaultWithIssuer(TokenAccesoService.EMISOR));
        return decodificador;
    }

    /** Hora oficial del servidor (UTC); en las pruebas se puede reemplazar. */
    @Bean
    Clock reloj() {
        return Clock.systemUTC();
    }

    /** Convierte la claim {@code rol} del token en la autoridad {@code ROLE_<rol>}. */
    private static JwtAuthenticationConverter convertidorDeRoles() {
        JwtGrantedAuthoritiesConverter roles = new JwtGrantedAuthoritiesConverter();
        roles.setAuthoritiesClaimName(TokenAccesoService.CLAIM_ROL);
        roles.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter convertidor = new JwtAuthenticationConverter();
        convertidor.setJwtGrantedAuthoritiesConverter(roles);
        return convertidor;
    }

    private static SecretKey clave(SeguridadPropiedades propiedades) {
        return new SecretKeySpec(propiedades.jwtSecreto().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    private static AuthenticationEntryPoint sinAutenticar() {
        return (peticion, respuesta, excepcion) -> escribirProblema(respuesta, HttpStatus.UNAUTHORIZED,
                "No autenticado", "Debes iniciar sesión para usar este recurso.");
    }

    private static AccessDeniedHandler sinPermiso() {
        return (peticion, respuesta, excepcion) -> escribirProblema(respuesta, HttpStatus.FORBIDDEN,
                "Sin permiso", "Tu rol no tiene acceso a este recurso.");
    }

    private static void escribirProblema(jakarta.servlet.http.HttpServletResponse respuesta, HttpStatus estado,
            String titulo, String detalle) throws java.io.IOException {
        respuesta.setStatus(estado.value());
        respuesta.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        respuesta.setCharacterEncoding(StandardCharsets.UTF_8.name());
        respuesta.getWriter().write("""
                {"type":"about:blank","title":"%s","status":%d,"detail":"%s"}""".formatted(titulo, estado.value(), detalle));
    }
}
