package com.jclinical.core.security;

/**
 * Se lanzó demasiadas veces un inicio de sesión fallido para un mismo correo en la ventana
 * vigente. Vive en el núcleo (como {@link ClinicAccessDeniedException}) para que el caso de uso
 * de login y el manejador global de errores HTTP puedan compartirla sin depender uno del otro.
 */
public class TooManyLoginAttemptsException extends RuntimeException {

    public static final String DEFAULT_MESSAGE = "Demasiados intentos. Intenta de nuevo en unos minutos.";

    public TooManyLoginAttemptsException() {
        super(DEFAULT_MESSAGE);
    }
}
