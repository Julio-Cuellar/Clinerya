package com.jclinical.payments.infra.config;

import com.jclinical.payments.domain.tx.Atomic;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

/**
 * {@link Atomic} sobre Spring: {@code PROPAGATION_REQUIRED} (participa de la transacción de quien
 * llama, p. ej. la del webhook de B8, o abre una) con rollback ante cualquier excepción no
 * verificada.
 */
public class TransactionTemplateAtomic implements Atomic {

    private final TransactionTemplate template;

    public TransactionTemplateAtomic(PlatformTransactionManager transactionManager) {
        this.template = new TransactionTemplate(transactionManager);
    }

    @Override
    public <T> T run(Supplier<T> work) {
        return template.execute(status -> work.get());
    }
}
