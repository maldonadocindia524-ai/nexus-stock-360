package cl.nexusstock.backend.catalogo;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Datos para crear o editar un producto.
 *
 * @param sku         código interno único (letras, números y guiones); se guarda en mayúsculas
 * @param nombre      nombre visible en la tienda y el POS
 * @param categoriaId categoría existente
 * @param marcaId     marca existente
 * @param precio      precio en pesos chilenos, sin IVA desglosado
 * @param serializado si cada unidad se controla por número de serie; solo se define al crear
 */
public record ProductoRequest(
        @NotBlank(message = "El SKU es obligatorio.")
        @Pattern(regexp = "^\\s*[A-Za-z0-9-]{3,40}\\s*$",
                message = "El SKU debe tener entre 3 y 40 letras, números o guiones.")
        String sku,

        @NotBlank(message = "El nombre es obligatorio.")
        @Size(min = 3, max = 200, message = "El nombre debe tener entre 3 y 200 caracteres.")
        String nombre,

        @NotNull(message = "La categoría es obligatoria.")
        @Positive
        Long categoriaId,

        @NotNull(message = "La marca es obligatoria.")
        @Positive
        Long marcaId,

        @NotNull(message = "El precio es obligatorio.")
        @DecimalMin(value = "0", message = "El precio no puede ser negativo.")
        @Digits(integer = 10, fraction = 2, message = "El precio admite hasta 10 dígitos y 2 decimales.")
        BigDecimal precio,

        Boolean serializado) {
}
