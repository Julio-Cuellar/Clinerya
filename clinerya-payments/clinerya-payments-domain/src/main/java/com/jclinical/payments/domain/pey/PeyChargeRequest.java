package com.jclinical.payments.domain.pey;

import java.util.Objects;
import java.util.UUID;

/**
 * Solicitud inmutable de emisión a Pey. Unidades: {@code amountCents} en centavos enteros de MXN;
 * {@code expirationSeconds} en segundos (Pey exige al menos 360; 0 = "sin expirar" está PROHIBIDO).
 * No hay llave idempotente: Pey no la ofrece.
 *
 * @param intentId intent de pago; viaja en {@code metadata.intentId} para correlacionar el webhook
 * @param amountCents monto positivo en centavos (push: máximo 1,000,000 pesos)
 * @param mode canal PUSH o QR
 * @param bankAccountId ULID de la cuenta de Pey que recibe el pago; null = cuenta CoDi de la API key
 * @param concept concepto visible para el pagador, no vacío, máximo 40 caracteres
 * @param expirationSeconds vigencia en segundos, mínimo 360
 * @param phoneNumber solo PUSH: 10 dígitos; null en QR
 */
public record PeyChargeRequest(UUID intentId, long amountCents, PeyChargeMode mode, String bankAccountId,
                               String concept, int expirationSeconds, String phoneNumber) {
    /** Tope de Pey para el push, en centavos (1,000,000 pesos). */
    private static final long MAX_PUSH_CENTS = 100_000_000L;

    public PeyChargeRequest {
        Objects.requireNonNull(intentId, "intentId es obligatorio");
        Objects.requireNonNull(mode, "mode es obligatorio");
        if (amountCents <= 0) throw new IllegalArgumentException("amountCents debe ser positivo");
        if (bankAccountId != null && bankAccountId.isBlank())
            throw new IllegalArgumentException("bankAccountId no puede estar vacío");
        if (concept == null || concept.isBlank() || concept.length() > 40)
            throw new IllegalArgumentException("concept es obligatorio y admite hasta 40 caracteres");
        if (expirationSeconds < 360)
            throw new IllegalArgumentException("expirationSeconds debe ser al menos 360 (0 = sin expirar está prohibido)");
        if (mode == PeyChargeMode.PUSH) {
            if (phoneNumber == null || !phoneNumber.matches("[0-9]{10}"))
                throw new IllegalArgumentException("phoneNumber debe tener 10 dígitos en un push");
            if (amountCents > MAX_PUSH_CENTS) throw new IllegalArgumentException("El push admite hasta 1,000,000 pesos");
        } else if (phoneNumber != null) {
            throw new IllegalArgumentException("phoneNumber solo aplica al push");
        }
    }

    /** Sin el teléfono (dato personal) para que no llegue a logs. */
    @Override
    public String toString() {
        return "PeyChargeRequest[intentId=" + intentId + ", amountCents=" + amountCents + ", mode=" + mode
                + ", expirationSeconds=" + expirationSeconds + "]";
    }
}
