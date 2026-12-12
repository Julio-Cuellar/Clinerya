/**
 * Emision del cobro CoDi del anticipo (B6) y consumo del comando de reintento (B6b), plan CLINYA-2 v4.19.
 *
 * <p>Reglas que este paquete hace cumplir: un solo intent vivo por solicitud (E4), idempotencia por
 * {@code payments.consumed_commands} y {@code source_event_id} (E5, F-02), transiciones por compare-and-set (I3),
 * eventos por outbox en la misma transaccion del cambio de estado (I5), orden de transacciones de §6.1 (la
 * llamada a Agenda y a Pey ocurre sin transaccion ni filas bloqueadas), un timeout o respuesta ambigua de Pey es
 * {@code UNKNOWN} y nunca se reemite (D-A), y sin PII en eventos, errores ni logs (I9).
 */
package com.jclinical.payments.domain.issuance;
