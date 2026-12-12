package com.jclinical.core.payments;

import java.util.Objects;
import java.util.UUID;

/**
 * Paciente de una solicitud de cita y su celular, para crear el intent de cobro y, solo en push, enviarlo a Pey.
 *
 * @param patientId   paciente registrado (id de correlación, sin FK)
 * @param phoneNumber celular nacional de 10 dígitos, o {@code null} si no se conoce; dato personal
 */
public record PaymentRequestContact(UUID patientId, String phoneNumber) {

    public PaymentRequestContact {
        Objects.requireNonNull(patientId, "patientId");
    }

    /** Sin el teléfono ni el paciente: este objeto no debe llegar a un log. */
    @Override
    public String toString() {
        return "PaymentRequestContact[redacted]";
    }
}
