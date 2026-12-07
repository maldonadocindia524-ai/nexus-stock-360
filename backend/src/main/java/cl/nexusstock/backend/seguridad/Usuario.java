package cl.nexusstock.backend.seguridad;

import java.time.Duration;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Cuenta de una persona o de un servicio del sistema (tabla {@code usuario}). */
@Entity
@Table(name = "usuario")
public class Usuario {

    /** Valor de {@code password_hash} de las cuentas que no pueden iniciar sesión con contraseña. */
    static final String SIN_CONTRASENA = "!";

    @Id
    @Column(name = "usuario_id")
    private Long id;

    @Column(nullable = false)
    private String nombre;

    @Column(nullable = false)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rol_id")
    private Rol rol;

    @Column(nullable = false)
    private boolean activo;

    @Column(name = "intentos_fallidos", nullable = false)
    private int intentosFallidos;

    @Column(name = "bloqueado_hasta")
    private Instant bloqueadoHasta;

    protected Usuario() {
    }

    /** Una cuenta puede iniciar sesión si está activa y tiene contraseña. */
    public boolean puedeIniciarSesion() {
        return activo && !SIN_CONTRASENA.equals(passwordHash) && !Rol.SISTEMA.equals(rol.getNombre());
    }

    public boolean estaBloqueado(Instant ahora) {
        return bloqueadoHasta != null && bloqueadoHasta.isAfter(ahora);
    }

    /**
     * Suma un intento fallido. Al llegar al máximo, bloquea la cuenta y reinicia el contador.
     *
     * @return {@code true} si este intento provocó el bloqueo
     */
    public boolean registrarIntentoFallido(int maxIntentos, Duration duracionBloqueo, Instant ahora) {
        intentosFallidos++;
        if (intentosFallidos >= maxIntentos) {
            intentosFallidos = 0;
            bloqueadoHasta = ahora.plus(duracionBloqueo);
            return true;
        }
        return false;
    }

    public void registrarIngresoExitoso() {
        intentosFallidos = 0;
        bloqueadoHasta = null;
    }

    public Long getId() {
        return id;
    }

    public String getNombre() {
        return nombre;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public Rol getRol() {
        return rol;
    }

    public boolean isActivo() {
        return activo;
    }

    public int getIntentosFallidos() {
        return intentosFallidos;
    }

    public Instant getBloqueadoHasta() {
        return bloqueadoHasta;
    }
}
