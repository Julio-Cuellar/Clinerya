package com.jclinical.core.payments;

import java.util.List;
import java.util.UUID;

/** Consulta pública de cuentas de Contabilidad aptas para recibir abonos CoDi. */
@FunctionalInterface
public interface CodiBankAccountsPort {

    /** Lista las cuentas elegibles de la clínica. Solo lectura. */
    List<BankAccount> listEligible(UUID clinicId);

    /** Identificador y nombre para el selector de cuentas. */
    record BankAccount(UUID id, String name) {}
}
