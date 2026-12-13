package com.jclinical.payments.infra.settings;

import com.jclinical.core.payments.CodiBankAccountsPort.BankAccount;
import com.jclinical.payments.domain.settings.ConnectionTestResult;
import com.jclinical.payments.domain.settings.ManagePeySettingsUseCase;
import com.jclinical.payments.domain.settings.PeySettingsView;
import org.springframework.dao.CannotSerializeTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** Guarda los cambios y la bitácora juntos. PostgreSQL rechaza escrituras que partieron de un estado obsoleto. */
final class TransactionalPeySettingsUseCase implements ManagePeySettingsUseCase {

    private final ManagePeySettingsUseCase settings;
    private final TransactionTemplate reads;
    private final TransactionTemplate writes;

    TransactionalPeySettingsUseCase(ManagePeySettingsUseCase settings, PlatformTransactionManager manager) {
        this.settings = settings;
        this.reads = new TransactionTemplate(manager);
        reads.setReadOnly(true);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.writes = new TransactionTemplate(manager);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
    }

    @Override
    public PeySettingsView getSettings(UUID userId, UUID clinicId) {
        return reads.execute(transaction -> settings.getSettings(userId, clinicId));
    }

    @Override
    public PeySettingsView updateCredentials(UUID userId, UUID clinicId, Credentials credentials) {
        return write(() -> settings.updateCredentials(userId, clinicId, credentials));
    }

    @Override
    public PeySettingsView updateAccount(UUID userId, UUID clinicId, AccountSettings account) {
        return write(() -> settings.updateAccount(userId, clinicId, account));
    }

    @Override
    public PeySettingsView removeSecret(UUID userId, UUID clinicId, SecretKind kind) {
        return write(() -> settings.removeSecret(userId, clinicId, kind));
    }

    @Override
    public PeySettingsView rotateWebhookKey(UUID userId, UUID clinicId) {
        return write(() -> settings.rotateWebhookKey(userId, clinicId));
    }

    @Override
    public ConnectionTestResult testConnection(UUID userId, UUID clinicId) {
        return write(() -> settings.testConnection(userId, clinicId));
    }

    @Override
    public List<BankAccount> listBankAccounts(UUID userId, UUID clinicId) {
        return reads.execute(transaction -> settings.listBankAccounts(userId, clinicId));
    }

    private <T> T write(Supplier<T> operation) {
        try {
            return writes.execute(transaction -> operation.get());
        } catch (TransactionSystemException failure) {
            // El gestor JDBC puede envolver un conflicto detectado al confirmar, fuera del callback.
            if (failure.getMostSpecificCause() instanceof SQLException sql && "40001".equals(sql.getSQLState())) {
                throw new CannotSerializeTransactionException("La configuración de Pey cambió durante la operación.");
            }
            throw failure;
        }
    }
}
