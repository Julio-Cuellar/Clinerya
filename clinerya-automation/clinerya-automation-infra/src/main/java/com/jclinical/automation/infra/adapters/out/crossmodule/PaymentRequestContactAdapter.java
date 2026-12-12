package com.jclinical.automation.infra.adapters.out.crossmodule;

import com.jclinical.automation.domain.ports.out.AppointmentRequestRepositoryPort;
import com.jclinical.core.payments.PaymentRequestContact;
import com.jclinical.core.payments.PaymentRequestContactPort;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de lectura que Automation ofrece a Payments (B6, plan CLINYA-2 A1): con solo {@code (clinicId, requestId)}
 * entrega el paciente de la solicitud y su celular nacional de 10 digitos. Automation lee sus propias tablas; Payments
 * no accede a ellas ni crea claves foraneas (regla 1.6). El resultado contiene datos personales y no se registra.
 * <p>
 * Solo lectura, sin efectos, idempotente; sin zona horaria.
 */
public class PaymentRequestContactAdapter implements PaymentRequestContactPort {

    private final AppointmentRequestRepositoryPort requests;

    public PaymentRequestContactAdapter(AppointmentRequestRepositoryPort requests) {
        this.requests = Objects.requireNonNull(requests, "requests");
    }

    @Override
    public Optional<PaymentRequestContact> findByRequest(UUID clinicId, UUID requestId) {
        return requests.findByIdAndClinicId(requestId, clinicId)
                .filter(request -> request.patientId() != null)
                .map(request -> new PaymentRequestContact(request.patientId(),
                        PatientDirectoryAdapter.nationalNumber(request.patientPhone())));
    }
}
