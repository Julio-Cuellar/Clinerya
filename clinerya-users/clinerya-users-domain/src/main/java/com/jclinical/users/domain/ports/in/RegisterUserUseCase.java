package com.jclinical.users.domain.ports.in;

import com.jclinical.users.domain.model.User;

import java.util.regex.Pattern;

public interface RegisterUserUseCase {
    User registerUser(RegisterUserCommand command);

    record RegisterUserCommand(
        String email,
        String password,
        String fullName,
        String clinicName
    ) {
        static final int MAX_EMAIL_LENGTH = 254;
        static final int MAX_NAME_LENGTH = 150;

        /** Una sola arroba, parte local sin espacios y dominio con al menos un punto y etiquetas no vacías. */
        private static final Pattern EMAIL_FORMAT =
                Pattern.compile("^[^@\\s]+@[^@\\s.]+(\\.[^@\\s.]+)+$");

        public RegisterUserCommand {
            if (email == null || email.trim().isBlank()) {
                throw new IllegalArgumentException("El correo electrónico es obligatorio");
            }
            if (password == null || password.trim().isBlank() || password.length() < 8) {
                throw new IllegalArgumentException("La contraseña debe tener al menos 8 caracteres");
            }
            if (fullName == null || fullName.trim().isBlank()) {
                throw new IllegalArgumentException("El nombre completo es obligatorio");
            }
            if (clinicName == null || clinicName.trim().isBlank()) {
                throw new IllegalArgumentException("El nombre de la clínica es obligatorio");
            }

            // Normalizar el correo y los nombres
            email = email.trim().toLowerCase();
            fullName = fullName.trim();
            clinicName = clinicName.trim();

            if (email.length() > MAX_EMAIL_LENGTH) {
                throw new IllegalArgumentException("El correo electrónico no puede superar los 254 caracteres");
            }
            if (!EMAIL_FORMAT.matcher(email).matches()) {
                throw new IllegalArgumentException("El correo electrónico no tiene un formato válido");
            }
            validateName(fullName, "El nombre completo");
            validateName(clinicName, "El nombre de la clínica");
        }

        private static void validateName(String value, String label) {
            if (value.length() > MAX_NAME_LENGTH) {
                throw new IllegalArgumentException(label + " no puede superar los 150 caracteres");
            }
            if (value.indexOf('<') >= 0 || value.indexOf('>') >= 0) {
                throw new IllegalArgumentException(label + " no puede contener los caracteres < o >");
            }
        }
    }
}
