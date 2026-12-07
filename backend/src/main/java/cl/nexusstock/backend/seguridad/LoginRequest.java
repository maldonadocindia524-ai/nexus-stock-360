package cl.nexusstock.backend.seguridad;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Cuerpo de {@code POST /api/auth/login}.
 *
 * @param email      correo de la cuenta
 * @param contrasena contraseña en texto plano (viaja por HTTPS y nunca se guarda ni se registra)
 */
public record LoginRequest(
        @NotBlank(message = "El email es obligatorio.")
        @Email(message = "El email no tiene un formato válido.")
        @Size(max = 254)
        String email,

        @NotBlank(message = "La contraseña es obligatoria.")
        @Size(max = 128, message = "La contraseña no puede superar 128 caracteres.")
        String contrasena) {

    @Override
    public String toString() {
        return "LoginRequest[email=" + email + ", contrasena=***]";
    }
}
