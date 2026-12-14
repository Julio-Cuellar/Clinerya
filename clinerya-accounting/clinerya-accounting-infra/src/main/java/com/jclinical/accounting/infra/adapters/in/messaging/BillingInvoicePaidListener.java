package com.jclinical.accounting.infra.adapters.in.messaging;

import com.jclinical.accounting.domain.ports.in.RecordSubscriptionRevenueUseCase;
import com.jclinical.accounting.infra.config.AccountingRabbitConfig;
import com.jclinical.core.events.BillingInvoicePaidEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Recibe las facturas de suscripción pagadas y las asienta en el libro de plataforma. Un evento incompleto
 * lanza una excepción: tras los reintentos del contenedor el mensaje pasa a la cola de errores
 * ({@code are.dlq}) en vez de perderse.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class BillingInvoicePaidListener {

    private final RecordSubscriptionRevenueUseCase revenueUseCase;

    @RabbitListener(queues = AccountingRabbitConfig.BILLING_INVOICE_PAID_QUEUE, containerFactory = "domainEventListenerContainerFactory")
    public void onBillingInvoicePaid(BillingInvoicePaidEvent event) {
        log.info(">>>> [ARE] Recibida factura de suscripción pagada {} (monto={} centavos)",
                event != null ? event.invoiceId() : null, event != null ? event.amountPaidCents() : null);
        revenueUseCase.recordInvoicePaid(event)
                .ifPresentOrElse(
                        entry -> log.info(">>>> [ARE] Póliza de plataforma generada: {} | Total: {}", entry.getId(), entry.totalDebits()),
                        () -> log.info(">>>> [ARE] Factura {} ya registrada o de $0 — no se generó póliza.", event.invoiceId()));
    }
}
