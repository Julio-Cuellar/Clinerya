package com.jclinical.automation.infra.adapters.out.crossmodule;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.model.AppointmentRequest.Status;
import com.jclinical.automation.domain.ports.out.AppointmentRequestRepositoryPort;
import com.jclinical.core.payments.PaymentRequestContact;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A1/B6: el puerto de lectura de Automation que usa Payments (solo con {@code requestId}). Entrega el paciente y el
 * celular nacional de 10 digitos; una solicitud sin paciente registrado o de otra clinica no existe para Payments.
 */
class PaymentRequestContactAdapterTest {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID REQUEST = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final UUID PATIENT = UUID.fromString("40000000-0000-0000-0000-000000000001");

    private final AppointmentRequestRepositoryPort requests = mock(AppointmentRequestRepositoryPort.class);
    private final PaymentRequestContactAdapter adapter = new PaymentRequestContactAdapter(requests);

    private AppointmentRequest request(UUID patientId, String phone) {
        return new AppointmentRequest(REQUEST, CLINIC, UUID.randomUUID(), patientId, "Paciente Demo", phone,
                UUID.randomUUID(), "Dra. Demo", LocalDateTime.of(2026, 12, 20, 10, 0), LocalDateTime.of(2026, 12, 20, 10, 30),
                UUID.randomUUID(), Status.AWAITING_PAYMENT, List.of(), null, null, LocalDateTime.of(2026, 12, 14, 9, 0),
                null);
    }

    @Test
    void returnsThePatientAndTheNationalPhoneFromAWhatsAppNumber() {
        when(requests.findByIdAndClinicId(REQUEST, CLINIC)).thenReturn(Optional.of(request(PATIENT, "5215512345678")));

        PaymentRequestContact contact = adapter.findByRequest(CLINIC, REQUEST).orElseThrow();

        assertEquals(PATIENT, contact.patientId());
        assertEquals("5512345678", contact.phoneNumber());
    }

    @Test
    void aMissingOrShortPhoneIsNullNotAnError() {
        when(requests.findByIdAndClinicId(REQUEST, CLINIC)).thenReturn(Optional.of(request(PATIENT, "123")));

        assertNull(adapter.findByRequest(CLINIC, REQUEST).orElseThrow().phoneNumber());
    }

    @Test
    void aRequestWithoutARegisteredPatientDoesNotExistForPayments() {
        when(requests.findByIdAndClinicId(REQUEST, CLINIC)).thenReturn(Optional.of(request(null, "5215512345678")));

        assertTrue(adapter.findByRequest(CLINIC, REQUEST).isEmpty());
    }

    @Test
    void aMissingRequestIsEmpty() {
        when(requests.findByIdAndClinicId(REQUEST, CLINIC)).thenReturn(Optional.empty());

        assertTrue(adapter.findByRequest(CLINIC, REQUEST).isEmpty());
    }

    @Test
    void theContactNeverPrintsPersonalData() {
        String text = new PaymentRequestContact(PATIENT, "5512345678").toString();

        assertFalse(text.contains("5512345678"));
        assertFalse(text.contains(PATIENT.toString()));
    }
}
