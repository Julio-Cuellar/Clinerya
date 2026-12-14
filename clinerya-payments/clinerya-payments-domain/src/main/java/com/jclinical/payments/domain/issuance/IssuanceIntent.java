package com.jclinical.payments.domain.issuance;

import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.pey.PeyChargeMode;

import java.util.Objects;
import java.util.UUID;

/**
 * Lo que B6 necesita de un intent para emitir: ids de correlacion, monto en centavos, canal y el seudonimo del
 * paciente (HMAC con llave versionada). No contiene el {@code patientId} ni el telefono (I9).
 */
public record IssuanceIntent(UUID id, UUID clinicId, UUID doctorStaffId, UUID requestId, UUID holdId,
                             int attemptNumber, long amountCents, PeyChargeMode channel, int maxReissues,
                             String patientHmac, String patientHmacKid, PaymentIntentStatus status) {

    public IssuanceIntent {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(clinicId, "clinicId");
        Objects.requireNonNull(doctorStaffId, "doctorStaffId");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(patientHmac, "patientHmac");
        Objects.requireNonNull(status, "status");
    }

    public IssuanceIntent withStatus(PaymentIntentStatus newStatus) {
        return new IssuanceIntent(id, clinicId, doctorStaffId, requestId, holdId, attemptNumber, amountCents, channel,
                maxReissues, patientHmac, patientHmacKid, newStatus);
    }

    /** Sin el seudonimo: aunque no es PII directa, no tiene por que llegar a un log. */
    @Override
    public String toString() {
        return "IssuanceIntent[id=" + id + ", requestId=" + requestId + ", attempt=" + attemptNumber + ", status="
                + status + "]";
    }
}
