package com.jclinical.payments.infra.adapters.out.crossmodule;

import com.jclinical.core.payments.PaymentRequestContactPort;
import com.jclinical.payments.domain.issuance.PayerContact;
import com.jclinical.payments.domain.issuance.PayerContactPort;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Lee el paciente de la solicitud por el contrato publico de {@code clinerya-core} que implementa Automation (A1);
 * Payments no conoce clases ni tablas de Automation. Solo lectura, sin efectos; los datos personales no se registran.
 */
public class CorePayerContactAdapter implements PayerContactPort {

    private final PaymentRequestContactPort contacts;

    public CorePayerContactAdapter(PaymentRequestContactPort contacts) {
        this.contacts = Objects.requireNonNull(contacts, "contacts");
    }

    @Override
    public Optional<PayerContact> find(UUID clinicId, UUID requestId) {
        return contacts.findByRequest(clinicId, requestId)
                .map(contact -> new PayerContact(contact.patientId(), contact.phoneNumber()));
    }
}
