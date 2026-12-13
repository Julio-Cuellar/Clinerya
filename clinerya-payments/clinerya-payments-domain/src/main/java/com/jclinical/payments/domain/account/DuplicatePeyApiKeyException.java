package com.jclinical.payments.domain.account;

/**
 * La API key de Pey ya está registrada en otra clínica. Una key identifica una sola cuenta de Pey y un solo webhook:
 * compartirla mezclaría cobros y notificaciones. El mensaje no incluye la key ni la otra clínica.
 */
public class DuplicatePeyApiKeyException extends RuntimeException {

    public DuplicatePeyApiKeyException() {
        super("Esa API key de Pey ya está registrada en otra clínica");
    }
}
