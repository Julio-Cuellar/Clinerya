package com.jclinical.core.payments;

import java.util.Optional;
import java.util.UUID;

/**
 * Puerto público (núcleo compartido) de lectura del paciente de una solicitud de cita con anticipo. Lo implementa el
 * módulo dueño de la solicitud (Automation, plan CLINYA-2 A1) y lo consume Payments (B6) para crear el intent: el
 * evento {@code request.resolved} no lleva {@code patientId} ni teléfono (I9), así que Payments pregunta solo con
 * {@code (clinicId, requestId)}. Ninguno de los dos módulos conoce clases del otro (reglas 1.5 y 1.6).
 */
public interface PaymentRequestContactPort {

    /**
     * Solo lectura, sin efectos ni zona horaria; idempotente. El resultado contiene datos personales: quien lo recibe
     * no debe registrarlo en logs, eventos ni mensajes de error.
     *
     * @param clinicId  clínica de la solicitud
     * @param requestId solicitud de cita de Automation
     * @return el paciente de la solicitud, o vacío si la solicitud no existe o no tiene paciente registrado
     */
    Optional<PaymentRequestContact> findByRequest(UUID clinicId, UUID requestId);
}
