package com.jclinical.accounting.domain.service;

import com.jclinical.accounting.domain.model.JournalEntry;
import com.jclinical.accounting.domain.model.JournalLine;
import com.jclinical.accounting.domain.ports.in.RecordSubscriptionRevenueUseCase;
import com.jclinical.accounting.domain.ports.out.JournalEntryRepositoryPort;
import com.jclinical.core.events.BillingInvoicePaidEvent;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Libro de plataforma: el ingreso de Clinerya por suscripciones se asienta como cualquier otra póliza
 * automática, pero en la clínica interna de Clinerya y no en la de quien paga.
 */
public class SubscriptionRevenueService implements RecordSubscriptionRevenueUseCase {

    static final String STRIPE_POR_COBRAR = "11500";
    static final String STRIPE_POR_COBRAR_NOMBRE = "Stripe por cobrar";
    static final String INGRESOS_SUSCRIPCIONES = "41100";
    static final String INGRESOS_SUSCRIPCIONES_NOMBRE = "Ingresos por suscripciones";
    static final String IVA_TRASLADADO = "21400";
    static final String IVA_TRASLADADO_NOMBRE = "IVA trasladado";
    static final String SOURCE_EVENT_TYPE = "StripeInvoicePaid";
    private static final String SUPPORTED_CURRENCY = "mxn";

    private final JournalEntryRepositoryPort repository;
    private final UUID platformClinicId;
    private final BigDecimal vatRate;

    /**
     * @param platformClinicId clínica interna de Clinerya; {@code null} si no se configuró
     * @param vatRate          tasa de IVA con la que Stripe cobra los precios (0.16)
     */
    public SubscriptionRevenueService(JournalEntryRepositoryPort repository, UUID platformClinicId,
                                      BigDecimal vatRate) {
        if (vatRate == null || vatRate.signum() < 0) {
            throw new IllegalArgumentException("La tasa de IVA no puede ser negativa.");
        }
        this.repository = repository;
        this.platformClinicId = platformClinicId;
        this.vatRate = vatRate;
    }

    @Override
    public Optional<JournalEntry> recordInvoicePaid(BillingInvoicePaidEvent event) {
        validate(event);
        if (event.amountPaidCents() == 0) {
            return Optional.empty();
        }
        if (platformClinicId == null) {
            throw new IllegalStateException(
                    "No hay clínica de plataforma configurada (app.billing.platform.clinic-id); no se puede asentar la factura "
                            + event.invoiceId() + ".");
        }
        UUID sourceId = sourceEventUuid(event.sourceEventId());
        if (repository.existsBySourceEventId(sourceId)) {
            return Optional.empty();
        }

        BigDecimal total = BigDecimal.valueOf(event.amountPaidCents(), 2);
        BigDecimal net = total.divide(BigDecimal.ONE.add(vatRate), 2, RoundingMode.HALF_UP);
        BigDecimal vat = total.subtract(net);
        BigDecimal zero = BigDecimal.ZERO.setScale(2);

        JournalEntry entry = JournalEntry.builder()
                .id(UUID.randomUUID())
                .clinicId(platformClinicId)
                .description("Suscripción Clinerya " + event.planCode() + " - factura " + event.invoiceId())
                .entryDate(event.paidAt().atZone(ZoneId.systemDefault()).toLocalDate())
                .sourceEventType(SOURCE_EVENT_TYPE)
                .sourceEventId(sourceId)
                .createdAt(LocalDateTime.now(ZoneId.systemDefault()))
                .lines(List.of(
                        line(STRIPE_POR_COBRAR, STRIPE_POR_COBRAR_NOMBRE, total, zero),
                        line(INGRESOS_SUSCRIPCIONES, INGRESOS_SUSCRIPCIONES_NOMBRE, zero, net),
                        line(IVA_TRASLADADO, IVA_TRASLADADO_NOMBRE, zero, vat)))
                .build();
        entry.validateBalanced();
        return Optional.of(repository.save(entry));
    }

    /**
     * El diario identifica el origen con un UUID y el evento de Billing trae un texto estable por factura
     * ("stripe-invoice:in_..."): se deriva un UUID determinista del texto, así un reenvío da el mismo valor.
     */
    static UUID sourceEventUuid(String sourceEventId) {
        return UUID.nameUUIDFromBytes(sourceEventId.trim().getBytes(StandardCharsets.UTF_8));
    }

    private static void validate(BillingInvoicePaidEvent event) {
        if (event == null) {
            throw new IllegalArgumentException("El evento de factura pagada es obligatorio.");
        }
        if (event.sourceEventId() == null || event.sourceEventId().isBlank()) {
            throw new IllegalArgumentException("El evento de factura pagada no trae sourceEventId.");
        }
        if (event.clinicId() == null) {
            throw new IllegalArgumentException("La factura " + event.invoiceId() + " no indica la clínica que pagó.");
        }
        if (event.paidAt() == null) {
            throw new IllegalArgumentException("La factura " + event.invoiceId() + " no trae fecha de pago.");
        }
        if (event.amountPaidCents() < 0) {
            throw new IllegalArgumentException("La factura " + event.invoiceId() + " trae un monto negativo.");
        }
        if (event.currency() == null || !SUPPORTED_CURRENCY.equals(event.currency().trim().toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException(
                    "La factura " + event.invoiceId() + " viene en una moneda no soportada: " + event.currency());
        }
    }

    private static JournalLine line(String code, String name, BigDecimal debit, BigDecimal credit) {
        return JournalLine.builder()
                .id(UUID.randomUUID())
                .accountCode(code)
                .accountName(name)
                .debit(debit)
                .credit(credit)
                .build();
    }
}
