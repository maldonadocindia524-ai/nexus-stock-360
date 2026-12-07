package cl.nexusstock.backend.comun;

import org.springframework.http.HttpStatus;

/**
 * Error esperable de una regla de negocio. {@link ManejadorErrores} lo convierte en una
 * respuesta RFC 9457 con el estado HTTP indicado.
 */
public class ErrorNegocio extends RuntimeException {

    private final HttpStatus estado;
    private final String titulo;
    private final String tipo;

    public ErrorNegocio(HttpStatus estado, String tipo, String titulo, String detalle) {
        super(detalle);
        this.estado = estado;
        this.tipo = tipo;
        this.titulo = titulo;
    }

    public static ErrorNegocio noEncontrado(String recurso, Object id) {
        return new ErrorNegocio(HttpStatus.NOT_FOUND, "no-encontrado", "No encontrado",
                "No existe " + recurso + " con id " + id + ".");
    }

    public static ErrorNegocio conflicto(String tipo, String detalle) {
        return new ErrorNegocio(HttpStatus.CONFLICT, tipo, "Conflicto con datos existentes", detalle);
    }

    public static ErrorNegocio sinPermiso(String detalle) {
        return new ErrorNegocio(HttpStatus.FORBIDDEN, "sin-permiso", "Sin permiso", detalle);
    }

    public static ErrorNegocio datoInvalido(String tipo, String detalle) {
        return new ErrorNegocio(HttpStatus.UNPROCESSABLE_CONTENT, tipo, "Datos no válidos", detalle);
    }

    public HttpStatus getEstado() {
        return estado;
    }

    public String getTitulo() {
        return titulo;
    }

    public String getTipo() {
        return tipo;
    }
}
