package com.jclinical.payments.domain.issuance;

import java.util.Objects;
import java.util.UUID;

/**
 * Paciente de una solicitud y su celular, tal como los entrega el puerto de lectura de Automation. {@code
 * phoneNumber} (10 digitos) solo se usa en push; puede ser {@code null}. Nunca se imprime (I9).
 */
public record PayerContact(UUID patientId, String phoneNumber) {

    public PayerContact {
        Objects.requireNonNull(patientId, "patientId");
    }

    @Override
    public String toString() {
        return "PayerContact[redacted]";
    }
}
