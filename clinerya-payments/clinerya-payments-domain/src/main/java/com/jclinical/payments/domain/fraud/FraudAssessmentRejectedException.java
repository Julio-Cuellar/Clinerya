package com.jclinical.payments.domain.fraud;

/**
 * Un {@code completed} que no se puede aplicar a su intent (p. ej. otra clínica). No es transitorio: el mensaje
 * termina en la DLQ tras los reintentos del listener y nunca se descarta en silencio. Sin datos personales.
 */
public class FraudAssessmentRejectedException extends IllegalArgumentException {

    public FraudAssessmentRejectedException(String message) {
        super(message);
    }
}
