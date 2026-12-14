package com.jclinical.core.payments;

import java.util.List;
import java.util.UUID;

/**
 * Puerto público (núcleo compartido) de SOLO LECTURA de los mensajes al paciente de un pago digital. Lo implementa
 * Automation (dueño de la cola de salida) y lo consume Payments para la línea de tiempo de «Pagos digitales».
 * Ninguno de los dos módulos conoce clases del otro (reglas 1.5 y 1.6).
 */
public interface PaymentMessageLogPort {

    /** Sin Automation: la sección de mensajes se muestra como «no disponible». */
    PaymentMessageLogPort NONE = (clinicId, intentId) -> List.of();

    /**
     * Mensajes de la clínica asociados al intent, del más antiguo al más reciente. Nunca devuelve teléfono ni cuerpo.
     * Solo se consideran filas de {@code clinicId}: un intent de otra clínica devuelve lista vacía.
     */
    List<PaymentMessageLog> findByIntent(UUID clinicId, UUID intentId);
}
