package com.jclinical.accounting.infra.config;

import com.jclinical.accounting.domain.model.JournalEntry;
import com.jclinical.accounting.domain.ports.in.RecordSubscriptionRevenueUseCase;
import com.jclinical.accounting.domain.service.SubscriptionRevenueService;
import com.jclinical.core.events.BillingInvoicePaidEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/** Envuelve el libro de plataforma en una transacción: la póliza y sus líneas se guardan completas o no se guardan. */
@Service
@Primary
@RequiredArgsConstructor
public class TransactionalSubscriptionRevenueUseCase implements RecordSubscriptionRevenueUseCase {

    private final SubscriptionRevenueService subscriptionRevenueService;

    @Override
    @Transactional
    public Optional<JournalEntry> recordInvoicePaid(BillingInvoicePaidEvent event) {
        return subscriptionRevenueService.recordInvoicePaid(event);
    }
}
