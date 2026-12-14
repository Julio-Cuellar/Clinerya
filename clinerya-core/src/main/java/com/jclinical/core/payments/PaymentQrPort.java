package com.jclinical.core.payments;

import java.util.Optional;
import java.util.UUID;

/**
 * Puerto publico (nucleo compartido) de lectura del QR de cobro de un intent. Lo implementa el modulo dueño del
 * intent (Payments, que guarda el texto en {@code payment_intents.qr_payload}) y lo consume Automation (A4b) para
 * entregarselo al paciente al procesar {@code payment.codi.issued}, cuyo contrato congelado no lleva el texto del QR.
 * Ninguno de los dos modulos conoce clases del otro ni accede a sus tablas (reglas 1.5 y 1.6).
 */
public interface PaymentQrPort {

    /**
     * Solo lectura, sin efectos ni zona horaria; idempotente. El resultado contiene el texto del QR: quien lo recibe no
     * debe registrarlo en logs, eventos ni mensajes de error.
     *
     * @param clinicId clinica del intent (aisla a las clinicas entre si)
     * @param intentId intent de Payments anunciado por {@code payment.codi.issued}
     * @return el QR si el intent existe, es de esa clinica, esta {@code ISSUED} y tiene texto; vacio en cualquier otro
     *         caso (el consumidor decide como alertar)
     */
    Optional<PaymentQr> findQr(UUID clinicId, UUID intentId);
}
