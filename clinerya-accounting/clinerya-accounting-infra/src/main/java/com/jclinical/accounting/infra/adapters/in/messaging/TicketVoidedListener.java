package com.jclinical.accounting.infra.adapters.in.messaging;

import com.jclinical.accounting.domain.ports.in.ManageJournalUseCase;
import com.jclinical.accounting.infra.config.AccountingRabbitConfig;
import com.jclinical.core.events.TicketVoidedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class TicketVoidedListener {

    private final ManageJournalUseCase journalUseCase;

    @RabbitListener(queues = AccountingRabbitConfig.TICKET_VOIDED_QUEUE, containerFactory = "domainEventListenerContainerFactory")
    public void onTicketVoided(TicketVoidedEvent event) {
        log.info(">>>> [ARE] Recibido PagoAnulado para ticket {}", event.ticketId());
        journalUseCase.recordTicketVoided(event)
                .ifPresentOrElse(
                        entry -> log.info(">>>> [ARE] Póliza de reversa generada: {} | Total: {}", entry.getId(), entry.totalCredits()),
                        () -> log.info(">>>> [ARE] Evento {} ya procesado — no se generó póliza duplicada.", event.eventId())
                );
    }
}
