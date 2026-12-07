package cl.nexusstock.backend.seguridad;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Refresh token rotativo (tabla {@code token_renovacion}). Solo se guarda el hash;
 * el token real lo tiene el navegador en una cookie HttpOnly.
 */
@Entity
@Table(name = "token_renovacion")
public class TokenRenovacion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "token_renovacion_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "usuario_id")
    private Usuario usuario;

    @Column(nullable = false)
    private UUID familia;

    @Column(name = "token_hash", nullable = false, unique = true)
    private String tokenHash;

    @Column(name = "creado_en", nullable = false)
    private Instant creadoEn;

    @Column(name = "expira_en", nullable = false)
    private Instant expiraEn;

    @Column(name = "usado_en")
    private Instant usadoEn;

    @Column(name = "revocado_en")
    private Instant revocadoEn;

    protected TokenRenovacion() {
    }

    TokenRenovacion(Usuario usuario, UUID familia, String tokenHash, Instant creadoEn, Instant expiraEn) {
        this.usuario = usuario;
        this.familia = familia;
        this.tokenHash = tokenHash;
        this.creadoEn = creadoEn;
        this.expiraEn = expiraEn;
    }

    public boolean fueUsado() {
        return usadoEn != null;
    }

    public boolean estaRevocado() {
        return revocadoEn != null;
    }

    public boolean estaVencido(Instant ahora) {
        return !expiraEn.isAfter(ahora);
    }

    public Long getId() {
        return id;
    }

    public Usuario getUsuario() {
        return usuario;
    }

    public UUID getFamilia() {
        return familia;
    }

    public Instant getExpiraEn() {
        return expiraEn;
    }
}
