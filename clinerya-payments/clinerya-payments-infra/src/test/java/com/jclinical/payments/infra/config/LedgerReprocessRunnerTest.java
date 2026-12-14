package com.jclinical.payments.infra.config;

import com.jclinical.payments.domain.agenda.HoldStatus;
import com.jclinical.payments.domain.agenda.HoldView;
import com.jclinical.payments.domain.conflict.HardConflictService;
import com.jclinical.payments.domain.ledger.InboxTransactionSource;
import com.jclinical.payments.domain.ledger.LedgerReprocessService;
import com.jclinical.payments.domain.tx.Atomic;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LedgerReprocessRunnerTest {

    @Test
    void theRunnerAsksTheSourceForOnePassWithTheConfiguredLimit() {
        AtomicInteger asked = new AtomicInteger();
        InboxTransactionSource source = max -> {
            asked.set(max);
            return java.util.List.of();
        };
        HardConflictService conflicts = new HardConflictService(null, null, null,
                id -> new HoldView(id, HoldStatus.UNKNOWN, null), Atomic.NONE, java.time.Clock.systemUTC(),
                java.util.UUID::randomUUID);

        new LedgerReprocessRunner(new LedgerReprocessService(source, conflicts), 250)
                .run(new DefaultApplicationArguments());

        assertEquals(250, asked.get());
    }
}
