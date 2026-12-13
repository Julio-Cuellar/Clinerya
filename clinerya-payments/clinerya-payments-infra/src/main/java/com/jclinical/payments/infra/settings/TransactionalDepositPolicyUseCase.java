package com.jclinical.payments.infra.settings;

import com.jclinical.payments.domain.settings.DepositPolicyView;
import com.jclinical.payments.domain.settings.ManageDepositPolicyUseCase;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.UUID;

/** Lee en transacción repetible y guarda política más auditoría en una transacción serializable. */
final class TransactionalDepositPolicyUseCase implements ManageDepositPolicyUseCase {
    private final ManageDepositPolicyUseCase delegate;
    private final TransactionTemplate reads, writes;
    TransactionalDepositPolicyUseCase(ManageDepositPolicyUseCase delegate, PlatformTransactionManager manager) {
        this.delegate = delegate;
        reads = new TransactionTemplate(manager);
        reads.setReadOnly(true); reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        writes = new TransactionTemplate(manager);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
    }
    @Override public DepositPolicyView getDepositPolicy(UUID user, UUID clinic) {
        return reads.execute(tx -> delegate.getDepositPolicy(user, clinic));
    }
    @Override public DepositPolicyView saveDepositPolicy(UUID user, UUID clinic, DepositPolicyCommand command) {
        return writes.execute(tx -> delegate.saveDepositPolicy(user, clinic, command));
    }
}
