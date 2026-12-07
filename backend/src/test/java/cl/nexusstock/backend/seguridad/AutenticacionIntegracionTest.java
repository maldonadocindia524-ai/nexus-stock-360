package cl.nexusstock.backend.seguridad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import cl.nexusstock.backend.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;

/**
 * Criterios de aceptación de HU-01 (inicio de sesión según el rol) contra un PostgreSQL real.
 * Usa las cuentas de demostración de los datos de prueba (contraseña «Nexus2026!»).
 * Cada prueba se revierte al terminar.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class AutenticacionIntegracionTest {

    private static final String CONTRASENA_DEMO = "Nexus2026!";
    private static final String ADMIN = "admin@nexusstock.test";
    private static final String VENDEDOR = "vendedor@nexusstock.test";
    private static final String COOKIE = AutenticacionController.COOKIE_RENOVACION;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JwtEncoder codificadorJwt;

    @Autowired
    private jakarta.persistence.EntityManager entityManager;

    @Nested
    class InicioDeSesion {

        @Test
        void con_credenciales_correctas_entrega_token_rol_y_cookie_segura() throws Exception {
            mvc.perform(login(VENDEDOR, CONTRASENA_DEMO))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.tokenAcceso").isNotEmpty())
                    .andExpect(jsonPath("$.tipo").value("Bearer"))
                    .andExpect(jsonPath("$.expiraEnSegundos").value(15 * 60))
                    .andExpect(jsonPath("$.usuario.email").value(VENDEDOR))
                    .andExpect(jsonPath("$.usuario.rol").value("VENDEDOR"))
                    .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                    .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("HttpOnly")))
                    .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Secure")))
                    .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("SameSite=Strict")))
                    .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Path=/api/auth")));
        }

        @Test
        void el_email_no_distingue_mayusculas() throws Exception {
            mvc.perform(login("Vendedor@NexusStock.TEST", CONTRASENA_DEMO)).andExpect(status().isOk());
        }

        @Test
        void contrasena_incorrecta_y_email_inexistente_responden_igual() throws Exception {
            String incorrecta = mvc.perform(login(VENDEDOR, "otra-clave"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andReturn().getResponse().getContentAsString();
            String inexistente = mvc.perform(login("nadie@nexusstock.test", "otra-clave"))
                    .andExpect(status().isUnauthorized())
                    .andReturn().getResponse().getContentAsString();

            // El mensaje no revela si el email está registrado.
            assertThat(incorrecta).isEqualTo(inexistente);
        }

        @Test
        void datos_incompletos_responden_400() throws Exception {
            mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"no-es-un-email\",\"contrasena\":\"\"}"))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void una_cuenta_desactivada_no_puede_ingresar() throws Exception {
            jdbc.update("update usuario set activo = false where email = ?", VENDEDOR);

            mvc.perform(login(VENDEDOR, CONTRASENA_DEMO)).andExpect(status().isUnauthorized());
        }

        @Test
        void la_cuenta_de_servicio_sistema_no_puede_ingresar_con_contrasena() throws Exception {
            mvc.perform(login("sistema@nexusstock.test", "!")).andExpect(status().isUnauthorized());
        }

        @Test
        void la_contrasena_se_guarda_como_hash_bcrypt() {
            String guardada = jdbc.queryForObject("select password_hash from usuario where email = ?", String.class, ADMIN);

            assertThat(guardada).startsWith("{bcrypt}$2").doesNotContain(CONTRASENA_DEMO);
        }
    }

    @Nested
    class LimiteDeIntentos {

        @Test
        void cinco_intentos_fallidos_bloquean_la_cuenta_aunque_luego_acierte() throws Exception {
            for (int intento = 1; intento <= 4; intento++) {
                mvc.perform(login(VENDEDOR, "clave-equivocada")).andExpect(status().isUnauthorized());
            }
            mvc.perform(login(VENDEDOR, "clave-equivocada"))
                    .andExpect(status().isLocked())
                    .andExpect(jsonPath("$.title").value("Cuenta bloqueada temporalmente"));

            mvc.perform(login(VENDEDOR, CONTRASENA_DEMO)).andExpect(status().isLocked());
        }

        @Test
        void al_vencer_el_bloqueo_puede_ingresar_y_el_contador_se_reinicia() throws Exception {
            jdbc.update("update usuario set intentos_fallidos = 3, bloqueado_hasta = now() - interval '1 minute' where email = ?",
                    VENDEDOR);

            mvc.perform(login(VENDEDOR, CONTRASENA_DEMO)).andExpect(status().isOk());
            entityManager.flush(); // la prueba comparte la transacción: se escribe antes de consultar por SQL

            Integer intentos = jdbc.queryForObject("select intentos_fallidos from usuario where email = ?", Integer.class, VENDEDOR);
            assertThat(intentos).isZero();
        }
    }

    @Nested
    class AccesoPorRol {

        @Test
        void sin_token_responde_401_en_formato_problem_json() throws Exception {
            mvc.perform(get("/api/auth/yo"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.title").value("No autenticado"));
        }

        @Test
        void con_token_valido_consulta_su_propia_cuenta() throws Exception {
            mvc.perform(get("/api/auth/yo").header(HttpHeaders.AUTHORIZATION, bearer(VENDEDOR)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.email").value(VENDEDOR))
                    .andExpect(jsonPath("$.rol").value("VENDEDOR"));
        }

        @Test
        void un_vendedor_no_puede_ver_las_cuentas_403() throws Exception {
            mvc.perform(get("/api/usuarios").header(HttpHeaders.AUTHORIZATION, bearer(VENDEDOR)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.title").value("Sin permiso"));
        }

        @Test
        void el_administrador_ve_las_cuentas_sin_hash_de_contrasena() throws Exception {
            mvc.perform(get("/api/usuarios").header(HttpHeaders.AUTHORIZATION, bearer(ADMIN)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(6))
                    .andExpect(content().string(not(containsString("bcrypt"))))
                    .andExpect(content().string(not(containsString("password"))));
        }

        @Test
        void un_token_alterado_se_rechaza() throws Exception {
            String token = tokenDe(VENDEDOR);
            String alterado = token.substring(0, token.length() - 4) + (token.endsWith("AAAA") ? "BBBB" : "AAAA");

            mvc.perform(get("/api/auth/yo").header(HttpHeaders.AUTHORIZATION, "Bearer " + alterado))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        void un_token_vencido_se_rechaza() throws Exception {
            Instant hace20Minutos = Instant.now().minus(20, ChronoUnit.MINUTES);
            JwtClaimsSet claims = JwtClaimsSet.builder()
                    .issuer(TokenAccesoService.EMISOR).subject("1").claim("rol", "ADMINISTRADOR")
                    .issuedAt(hace20Minutos).expiresAt(hace20Minutos.plus(15, ChronoUnit.MINUTES))
                    .build();
            String vencido = codificadorJwt.encode(
                    JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();

            mvc.perform(get("/api/usuarios").header(HttpHeaders.AUTHORIZATION, "Bearer " + vencido))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Nested
    class RenovacionYCierre {

        @Test
        void renovar_entrega_un_token_nuevo_y_rota_la_cookie() throws Exception {
            Cookie original = cookieDe(mvc.perform(login(VENDEDOR, CONTRASENA_DEMO)).andReturn());

            MvcResult renovado = mvc.perform(post("/api/auth/renovar").cookie(original))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.tokenAcceso").isNotEmpty())
                    .andReturn();

            assertThat(cookieDe(renovado).getValue()).isNotEqualTo(original.getValue());
        }

        @Test
        void reutilizar_un_token_ya_usado_revoca_toda_la_sesion() throws Exception {
            Cookie original = cookieDe(mvc.perform(login(VENDEDOR, CONTRASENA_DEMO)).andReturn());
            Cookie nueva = cookieDe(mvc.perform(post("/api/auth/renovar").cookie(original)).andReturn());

            // Alguien presenta de nuevo el token viejo (por ejemplo, uno robado).
            mvc.perform(post("/api/auth/renovar").cookie(original)).andExpect(status().isUnauthorized());

            // Por seguridad, también deja de servir el token legítimo más reciente.
            mvc.perform(post("/api/auth/renovar").cookie(nueva)).andExpect(status().isUnauthorized());
            assertThat(contarAuditoria("TOKEN_REUTILIZADO")).isEqualTo(1);
        }

        @Test
        void renovar_no_alarga_el_turno() throws Exception {
            Cookie original = cookieDe(mvc.perform(login(VENDEDOR, CONTRASENA_DEMO)).andReturn());
            Cookie nueva = cookieDe(mvc.perform(post("/api/auth/renovar").cookie(original)).andReturn());

            assertThat(nueva.getMaxAge()).isLessThanOrEqualTo(original.getMaxAge());
            Long expiraciones = jdbc.queryForObject(
                    "select count(distinct expira_en) from token_renovacion where usuario_id = (select usuario_id from usuario where email = ?)",
                    Long.class, VENDEDOR);
            assertThat(expiraciones).isEqualTo(1);
        }

        @Test
        void sin_cookie_o_con_cookie_desconocida_responde_401() throws Exception {
            mvc.perform(post("/api/auth/renovar")).andExpect(status().isUnauthorized());
            mvc.perform(post("/api/auth/renovar").cookie(new Cookie(COOKIE, "inventado")))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        void cerrar_sesion_invalida_la_renovacion_y_borra_la_cookie() throws Exception {
            Cookie original = cookieDe(mvc.perform(login(VENDEDOR, CONTRASENA_DEMO)).andReturn());

            mvc.perform(post("/api/auth/cerrar-sesion").cookie(original))
                    .andExpect(status().isNoContent())
                    .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));

            mvc.perform(post("/api/auth/renovar").cookie(original)).andExpect(status().isUnauthorized());
        }

        @Test
        void en_la_base_de_datos_solo_se_guarda_el_hash_del_token() throws Exception {
            Cookie original = cookieDe(mvc.perform(login(VENDEDOR, CONTRASENA_DEMO)).andReturn());

            Long conTokenReal = jdbc.queryForObject("select count(*) from token_renovacion where token_hash = ?",
                    Long.class, original.getValue());
            assertThat(conTokenReal).isZero();
        }
    }

    @Nested
    class Auditoria {

        @Test
        void registra_ingresos_exitosos_fallidos_y_cierres_sin_guardar_contrasenas() throws Exception {
            Cookie cookie = cookieDe(mvc.perform(login(ADMIN, CONTRASENA_DEMO)).andReturn());
            mvc.perform(login(ADMIN, "clave-equivocada"));
            mvc.perform(post("/api/auth/cerrar-sesion").cookie(cookie));

            assertThat(contarAuditoria("LOGIN_EXITOSO")).isEqualTo(1);
            assertThat(contarAuditoria("LOGIN_FALLIDO")).isEqualTo(1);
            assertThat(contarAuditoria("LOGOUT")).isEqualTo(1);
            Long conContrasena = jdbc.queryForObject(
                    "select count(*) from auditoria where detalle::text like '%Nexus2026%' or detalle::text like '%clave-equivocada%'",
                    Long.class);
            assertThat(conContrasena).isZero();
        }
    }

    private static org.springframework.test.web.servlet.RequestBuilder login(String email, String contrasena) {
        return post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"contrasena\":\"%s\"}".formatted(email, contrasena));
    }

    private String tokenDe(String email) throws Exception {
        String cuerpo = mvc.perform(login(email, CONTRASENA_DEMO)).andReturn().getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.read(cuerpo, "$.tokenAcceso");
    }

    private String bearer(String email) throws Exception {
        return "Bearer " + tokenDe(email);
    }

    private static Cookie cookieDe(MvcResult resultado) {
        Cookie cookie = resultado.getResponse().getCookie(COOKIE);
        assertThat(cookie).as("cookie de renovación").isNotNull();
        return cookie;
    }

    private long contarAuditoria(String accion) {
        return jdbc.queryForObject("select count(*) from auditoria where accion = ?", Long.class, accion);
    }
}
