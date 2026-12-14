package com.jclinical.payments.domain.pey;

import java.util.List;
import java.util.Objects;

/** Resultado de consulta, con distinción entre ausencia probada y consulta no concluyente. */
public sealed interface PeyChargeLookupResult permits PeyChargeLookupResult.Found, PeyChargeLookupResult.ConclusiveNotFound, PeyChargeLookupResult.Inconclusive {
    /** El cobro existe; {@code payments} son sus transacciones PAID (vacía si ninguna; un QR admite varias). */
    record Found(PeyCharge charge, List<PeyPayment> payments) implements PeyChargeLookupResult {
        public Found {
            Objects.requireNonNull(charge, "charge es obligatorio");
            payments = List.copyOf(Objects.requireNonNull(payments, "payments es obligatorio"));
        }
    }
    /** HTTP 404 de Pey: el cobro no existe para esta API key. */
    record ConclusiveNotFound() implements PeyChargeLookupResult { }
    /** Timeout, 5xx, 429, 401 o cuerpo ilegible: no prueba nada. */
    record Inconclusive() implements PeyChargeLookupResult { }
}
