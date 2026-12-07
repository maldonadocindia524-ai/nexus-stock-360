package cl.nexusstock.backend.seguridad;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Perfil de acceso (tabla {@code rol}). Los roles se crean por migración, no desde la API. */
@Entity
@Table(name = "rol")
public class Rol {

    /** Nombres de los roles definidos en V2__seguridad.sql. */
    public static final String ADMINISTRADOR = "ADMINISTRADOR";
    public static final String SUPERVISOR = "SUPERVISOR";
    public static final String VENDEDOR = "VENDEDOR";
    public static final String BODEGUERO = "BODEGUERO";
    public static final String CLIENTE = "CLIENTE";
    public static final String SISTEMA = "SISTEMA";

    @Id
    @Column(name = "rol_id")
    private Long id;

    @Column(nullable = false, unique = true)
    private String nombre;

    protected Rol() {
    }

    public Long getId() {
        return id;
    }

    public String getNombre() {
        return nombre;
    }
}
