package com.jclinical.accounting.domain.ports.in;

import com.jclinical.accounting.domain.model.JournalEntry;
import com.jclinical.core.events.BillingInvoicePaidEvent;

import java.util.Optional;

/** Registra en el libro de la plataforma el ingreso que Clinerya recibe por las suscripciones de las clínicas. */
public interface RecordSubscriptionRevenueUseCase {

    /**
     * Asienta una factura de suscripción pagada en Stripe en la clínica interna de Clinerya.
     * Débito Stripe por cobrar (11500) por el total cobrado; crédito Ingresos por suscripciones (41100)
     * por el importe sin IVA y crédito IVA trasladado (21400) por el impuesto.
     * Idempotente por {@code sourceEventId}: un reenvío no crea una póliza nueva.
     *
     * @return la póliza creada, o vacío si el evento ya se registró o la factura es de $0 (prueba)
     * @throws IllegalArgumentException si el evento llega incompleto o con datos que no se pueden asentar
     * @throws IllegalStateException si la clínica de plataforma no está configurada
     */
    Optional<JournalEntry> recordInvoicePaid(BillingInvoicePaidEvent event);
}
