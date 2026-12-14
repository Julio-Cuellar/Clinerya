package com.jclinical.payments.infra.adapters.in.messaging;

import com.jclinical.core.events.PaymentStaffActionProcessedEvent;
import com.jclinical.payments.domain.digital.PaymentStaffAction;
import com.jclinical.payments.domain.digital.PaymentStaffActionStore;
import com.jclinical.payments.domain.tx.Atomic;
import com.jclinical.payments.infra.config.PaymentsRabbitConfig;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.time.Clock;
import java.util.Objects;

/** Cierra acciones con resultado de Automation; la actualización por clinic/action es idempotente. */
@ConditionalOnProperty(prefix = "app.payments.digital", name = "enabled", havingValue = "true", matchIfMissing = true)
public class StaffActionProcessedListener {
    private final PaymentStaffActionStore actions;
    private final Atomic atomic;
    private final Clock clock;

    public StaffActionProcessedListener(PaymentStaffActionStore actions, Atomic atomic) {
        this(actions, atomic, Clock.systemUTC());
    }

    StaffActionProcessedListener(PaymentStaffActionStore actions, Atomic atomic, Clock clock) {
        this.actions = Objects.requireNonNull(actions);
        this.atomic = Objects.requireNonNull(atomic);
        this.clock = Objects.requireNonNull(clock);
    }

    @RabbitListener(queues = PaymentsRabbitConfig.STAFF_ACTION_PROCESSED_QUEUE,
            containerFactory = "domainEventListenerContainerFactory")
    public void onProcessed(PaymentStaffActionProcessedEvent event) {
        if (event == null || event.clinicId() == null || event.actionId() == null || event.outcome() == null) return;
        PaymentStaffAction.Status status = PaymentStaffActionProcessedEvent.ENQUEUED.equals(event.outcome())
                ? PaymentStaffAction.Status.COMPLETED : PaymentStaffAction.Status.REJECTED;
        atomic.run(() -> actions.markProcessed(event.clinicId(), event.actionId(), status, event.outcome(), clock.instant()));
    }
}
