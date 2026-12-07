package cl.nexusstock.backend.comun;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Respuestas de error en formato RFC 9457 ({@code application/problem+json}) para toda la API.
 * Los errores de validación incluyen {@code errores}: campo → mensaje, para mostrarlos junto a cada campo.
 */
@RestControllerAdvice
public class ManejadorErrores extends ResponseEntityExceptionHandler {

    static final String BASE_TIPOS = "https://nexusstock.cl/problemas/";

    @ExceptionHandler(ErrorNegocio.class)
    ProblemDetail errorNegocio(ErrorNegocio error) {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(error.getEstado(), error.getMessage());
        problema.setTitle(error.getTitulo());
        problema.setType(URI.create(BASE_TIPOS + error.getTipo()));
        return problema;
    }

    /**
     * Respaldo: si dos peticiones simultáneas pasan la validación previa, la restricción
     * de la base de datos (por ejemplo, UNIQUE) detiene la segunda.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail violacionIntegridad(DataIntegrityViolationException error) {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "La operación entra en conflicto con datos existentes. Actualiza la página e intenta de nuevo.");
        problema.setTitle("Conflicto con datos existentes");
        problema.setType(URI.create(BASE_TIPOS + "integridad"));
        return problema;
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException error,
            HttpHeaders cabeceras, HttpStatusCode estado, WebRequest peticion) {
        Map<String, String> errores = new LinkedHashMap<>();
        error.getBindingResult().getFieldErrors()
                .forEach(campo -> errores.putIfAbsent(campo.getField(), campo.getDefaultMessage()));
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "Revisa los datos ingresados.");
        problema.setTitle("Datos incompletos o con formato incorrecto");
        problema.setType(URI.create(BASE_TIPOS + "validacion"));
        problema.setProperty("errores", errores);
        return ResponseEntity.badRequest().body(problema);
    }
}
