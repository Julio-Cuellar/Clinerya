package com.jclinical.app.payments;

import com.jclinical.accounting.domain.model.BankAccountType;
import com.jclinical.accounting.domain.model.OperationalAccountKind;
import com.jclinical.accounting.domain.ports.in.ManageOpeningBalancesUseCase;
import com.jclinical.payments.domain.settings.ClinicBankAccountsPort;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/** Usa la consulta pública de Contabilidad para ofrecer cuentas bancarias activas de débito en MXN. */
@Component
public class CodiBankAccountsAdapter implements ClinicBankAccountsPort {

    private final ManageOpeningBalancesUseCase openingBalances;

    /** Recibe el catálogo de cuentas de Contabilidad. */
    public CodiBankAccountsAdapter(ManageOpeningBalancesUseCase openingBalances) {
        this.openingBalances = openingBalances;
    }

    @Override
    public List<BankAccount> listEligible(UUID clinicId) {
        return openingBalances.listBankAccounts(clinicId).stream()
                .filter(account -> clinicId.equals(account.getClinicId()) && account.isActive())
                .filter(account -> account.getAccountType() == BankAccountType.DEBIT)
                .filter(account -> account.getAccountKind() == OperationalAccountKind.BANK)
                .filter(account -> "MXN".equals(account.getCurrency()))
                .map(account -> new BankAccount(account.getId(), account.displayName()))
                .toList();
    }
}
