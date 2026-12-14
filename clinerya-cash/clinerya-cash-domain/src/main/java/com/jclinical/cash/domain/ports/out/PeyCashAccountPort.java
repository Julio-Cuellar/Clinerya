package com.jclinical.cash.domain.ports.out;

import java.util.Optional;
import java.util.UUID;

/** Cuenta bancaria CoDi de la clínica donde Cash registra los anticipos cobrados por Pey. */
public interface PeyCashAccountPort {
    /** @return la cuenta de Accounting configurada para Pey en la clínica, si existe y está activa. */
    Optional<UUID> findCashBankAccountId(UUID clinicId);
}
