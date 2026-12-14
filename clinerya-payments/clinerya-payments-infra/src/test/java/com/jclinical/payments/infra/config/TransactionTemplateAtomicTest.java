package com.jclinical.payments.infra.config;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.TransactionDefinition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TransactionTemplateAtomicTest {

    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final TransactionTemplateAtomic atomic = new TransactionTemplateAtomic(manager);

    @Test
    void commitsWhenTheWorkSucceedsAndReturnsItsResult() {
        SimpleTransactionStatus status = new SimpleTransactionStatus();
        when(manager.getTransaction(any(TransactionDefinition.class))).thenReturn(status);

        assertEquals("ok", atomic.run(() -> "ok"));

        verify(manager).commit(status);
        verify(manager, never()).rollback(any());
    }

    @Test
    void rollsBackAndRethrowsWhenTheWorkFails() {
        SimpleTransactionStatus status = new SimpleTransactionStatus();
        when(manager.getTransaction(any(TransactionDefinition.class))).thenReturn(status);

        IllegalStateException boom = assertThrows(IllegalStateException.class, () -> atomic.run(() -> {
            throw new IllegalStateException("boom");
        }));

        assertEquals("boom", boom.getMessage());
        verify(manager).rollback(status);
        verify(manager, never()).commit(any());
    }

    @Test
    void joinsAnExistingTransactionInsteadOfOpeningAnotherOne() {
        when(manager.getTransaction(any(TransactionDefinition.class))).thenAnswer(invocation -> {
            TransactionDefinition definition = invocation.getArgument(0);
            assertEquals(TransactionDefinition.PROPAGATION_REQUIRED, definition.getPropagationBehavior());
            return new SimpleTransactionStatus();
        });

        atomic.run(() -> null);
    }
}
