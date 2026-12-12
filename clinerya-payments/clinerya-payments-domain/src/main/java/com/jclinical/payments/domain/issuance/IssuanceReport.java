package com.jclinical.payments.domain.issuance;

import com.jclinical.payments.domain.intent.PaymentIntentStatus;

/**
 * Resultado de procesar una orden de emision.
 *
 * @param outcome valor de {@link IssuanceOutcomes} guardado en {@code consumed_commands}
 * @param replay {@code true} si el comando ya estaba consumido (reentrega o replay)
 * @param intentStatus estado final del intent, o {@code null} si no hay intent (rechazos sin intent)
 */
public record IssuanceReport(String outcome, boolean replay, PaymentIntentStatus intentStatus) {
}
