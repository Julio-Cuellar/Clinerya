package com.jclinical.payments.domain.webhook;

import java.util.Optional;

/** Lee los campos mínimos del cuerpo crudo. Vacío si el cuerpo no es JSON. */
@FunctionalInterface
public interface PeyWebhookPayloadReader {
    Optional<PeyWebhookFields> read(String rawBody);
}
