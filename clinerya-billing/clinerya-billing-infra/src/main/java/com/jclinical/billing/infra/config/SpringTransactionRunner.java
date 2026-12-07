package com.jclinical.billing.infra.config;

import com.jclinical.billing.domain.ports.out.TransactionRunnerPort;
import java.util.function.Supplier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Ejecuta el trabajo en una transacción; si ya hay una abierta se une a ella. */
public class SpringTransactionRunner implements TransactionRunnerPort {

    private final TransactionTemplate template;

    public SpringTransactionRunner(PlatformTransactionManager transactionManager) {
        this.template = new TransactionTemplate(transactionManager);
    }

    @Override
    public <T> T inTransaction(Supplier<T> work) {
        return template.execute(status -> work.get());
    }
}
