package cl.nexusstock.backend.catalogo;

import java.math.BigDecimal;
import java.time.Instant;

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
 * Instrumento o accesorio del catálogo (tabla {@code producto}).
 * Un producto no se borra: se desactiva, para conservar su historial de ventas e inventario.
 */
@Entity
@Table(name = "producto")
public class Producto {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "producto_id")
    private Long id;

    @Column(nullable = false, unique = true)
    private String sku;

    @Column(nullable = false)
    private String nombre;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "categoria_id")
    private Categoria categoria;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "marca_id")
    private Marca marca;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal precio;

    /** Se define al crear y no cambia: las unidades con número de serie dependen de él. */
    @Column(nullable = false, updatable = false)
    private boolean serializado;

    @Column(nullable = false)
    private boolean activo;

    @Column(name = "creado_en", nullable = false, updatable = false)
    private Instant creadoEn;

    protected Producto() {
    }

    Producto(String sku, String nombre, Categoria categoria, Marca marca, BigDecimal precio, boolean serializado,
            Instant creadoEn) {
        this.sku = sku;
        this.nombre = nombre;
        this.categoria = categoria;
        this.marca = marca;
        this.precio = precio;
        this.serializado = serializado;
        this.activo = true;
        this.creadoEn = creadoEn;
    }

    void editar(String sku, String nombre, Categoria categoria, Marca marca, BigDecimal precio) {
        this.sku = sku;
        this.nombre = nombre;
        this.categoria = categoria;
        this.marca = marca;
        this.precio = precio;
    }

    void cambiarActivo(boolean activo) {
        this.activo = activo;
    }

    public Long getId() {
        return id;
    }

    public String getSku() {
        return sku;
    }

    public String getNombre() {
        return nombre;
    }

    public Categoria getCategoria() {
        return categoria;
    }

    public Marca getMarca() {
        return marca;
    }

    public BigDecimal getPrecio() {
        return precio;
    }

    public boolean isSerializado() {
        return serializado;
    }

    public boolean isActivo() {
        return activo;
    }

    public Instant getCreadoEn() {
        return creadoEn;
    }
}
