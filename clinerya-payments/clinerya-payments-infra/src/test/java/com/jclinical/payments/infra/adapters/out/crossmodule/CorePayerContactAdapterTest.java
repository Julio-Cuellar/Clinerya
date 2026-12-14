package com.jclinical.payments.infra.adapters.out.crossmodule;

import com.jclinical.core.payments.PaymentRequestContact;
import com.jclinical.core.payments.PaymentRequestContactPort;
import com.jclinical.payments.domain.issuance.PayerContact;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A1/B6: Payments consume el puerto de lectura de Automation por el contrato publico de core. */
class CorePayerContactAdapterTest {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID REQUEST = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final UUID PATIENT = UUID.fromString("40000000-0000-0000-0000-000000000001");

    @Test
    void translatesTheCoreContactIntoThePaymentsPortModel() {
        PaymentRequestContactPort core = (clinicId, requestId) ->
                clinicId.equals(CLINIC) && requestId.equals(REQUEST)
                        ? Optional.of(new PaymentRequestContact(PATIENT, "5512345678")) : Optional.empty();

        PayerContact contact = new CorePayerContactAdapter(core).find(CLINIC, REQUEST).orElseThrow();

        assertEquals(PATIENT, contact.patientId());
        assertEquals("5512345678", contact.phoneNumber());
    }

    @Test
    void anUnknownRequestIsEmpty() {
        PaymentRequestContactPort core = (clinicId, requestId) -> Optional.empty();

        assertTrue(new CorePayerContactAdapter(core).find(CLINIC, REQUEST).isEmpty());
    }
}
