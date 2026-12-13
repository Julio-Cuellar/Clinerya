package com.jclinical.payments.domain.settings;

/** Resultado de la comprobación de solo lectura, con un mensaje seguro para mostrar al usuario. */
public record ConnectionTestResult(Status status, String message) {

    /** Resultado que consume la pantalla de configuración. */
    public enum Status { OK, INVALID_KEY, UNREACHABLE, NOT_CONFIGURED }
}
