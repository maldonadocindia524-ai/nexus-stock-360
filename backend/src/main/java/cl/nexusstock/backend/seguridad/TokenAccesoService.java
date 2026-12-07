package cl.nexusstock.backend.seguridad;

import java.time.Instant;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/**
 * Emite los tokens de acceso (JWT firmado con HS256). Son de corta duración y el
 * frontend los guarda solo en memoria (informe, sección 14.1).
 */
@Service
public class TokenAccesoService {

    static final String EMISOR = "nexus-stock-360";
    static final String CLAIM_ROL = "rol";
    static final String CLAIM_NOMBRE = "nombre";
    static final String CLAIM_EMAIL = "email";

    private final JwtEncoder codificador;
    private final SeguridadPropiedades propiedades;

    public TokenAccesoService(JwtEncoder codificador, SeguridadPropiedades propiedades) {
        this.codificador = codificador;
        this.propiedades = propiedades;
    }

    public TokenAcceso emitir(Usuario usuario, Instant ahora) {
        Instant expira = ahora.plus(propiedades.duracionAcceso());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(EMISOR)
                .subject(usuario.getId().toString())
                .issuedAt(ahora)
                .expiresAt(expira)
                .claim(CLAIM_ROL, usuario.getRol().getNombre())
                .claim(CLAIM_NOMBRE, usuario.getNombre())
                .claim(CLAIM_EMAIL, usuario.getEmail())
                .build();
        JwsHeader cabecera = JwsHeader.with(MacAlgorithm.HS256).build();
        String valor = codificador.encode(JwtEncoderParameters.from(cabecera, claims)).getTokenValue();
        return new TokenAcceso(valor, expira);
    }

    public record TokenAcceso(String valor, Instant expiraEn) {
    }
}
