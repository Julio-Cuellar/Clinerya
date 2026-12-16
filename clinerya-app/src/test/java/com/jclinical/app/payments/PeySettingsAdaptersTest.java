package com.jclinical.app.payments;

import com.jclinical.accounting.domain.model.BankAccount;
import com.jclinical.accounting.domain.model.BankAccountType;
import com.jclinical.accounting.domain.model.OperationalAccountKind;
import com.jclinical.accounting.domain.ports.in.ManageOpeningBalancesUseCase;
import com.jclinical.core.payments.CodiBankAccountsPort;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.domain.ports.out.UserRepositoryPort;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PeySettingsAdaptersTest {

    private static final UUID CLINIC = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();

    @Test
    void exposesOnlyActiveMxnDebitBankAccountsFromTheClinic() {
        var openingBalances = mock(ManageOpeningBalancesUseCase.class);
        BankAccount eligible = bank(CLINIC, true, BankAccountType.DEBIT, OperationalAccountKind.BANK, "MXN");
        when(openingBalances.listBankAccounts(CLINIC)).thenReturn(List.of(eligible,
                bank(CLINIC, false, BankAccountType.DEBIT, OperationalAccountKind.BANK, "MXN"),
                bank(CLINIC, true, BankAccountType.CREDIT, OperationalAccountKind.BANK, "MXN"),
                bank(CLINIC, true, BankAccountType.DEBIT, OperationalAccountKind.PETTY_CASH, "MXN"),
                bank(CLINIC, true, BankAccountType.DEBIT, OperationalAccountKind.BANK, "USD"),
                bank(UUID.randomUUID(), true, BankAccountType.DEBIT, OperationalAccountKind.BANK, "MXN")));
        CodiBankAccountsPort port = new CodiBankAccountsAdapter(openingBalances);

        assertEquals(List.of(new CodiBankAccountsPort.BankAccount(eligible.getId(), "Pruebas ****1234")),
                port.listEligible(CLINIC));
        verify(openingBalances).listBankAccounts(CLINIC);
    }

    @Test
    void permissionDelegatesToClinicIntegrationsCheck() {
        var staff = mock(StaffPermissionCheckerPort.class);
        when(staff.hasPermission(CLINIC, USER, StaffPermission.MANAGE_INTEGRATIONS)).thenReturn(true);
        var adapter = new PeySettingsPermissionAdapter(staff);
        assertTrue(adapter.canManageIntegrations(USER, CLINIC));
        assertFalse(adapter.canManageIntegrations(USER, UUID.randomUUID()));
        verify(staff).hasPermission(CLINIC, USER, StaffPermission.MANAGE_INTEGRATIONS);
    }

    @Test
    void codiPaymentsPermissionAloneCannotManagePeySettings() {
        var staff = mock(StaffPermissionCheckerPort.class);
        when(staff.hasPermission(CLINIC, USER, StaffPermission.MANAGE_CODI_PAYMENTS)).thenReturn(true);
        assertFalse(new PeySettingsPermissionAdapter(staff).canManageIntegrations(USER, CLINIC));
    }

    @Test
    void resolvesTheCurrentPrincipalToTheUserId() {
        var users = mock(UserRepositoryPort.class);
        var user = mock(User.class);
        when(user.getId()).thenReturn(USER);
        when(users.findByEmail("pey-settings@example.test")).thenReturn(Optional.of(user));
        var resolver = new PeySettingsUserResolver(users);
        assertEquals(USER, resolver.resolve(() -> "pey-settings@example.test"));
        assertNull(resolver.resolve(() -> "unknown@example.test"));
        assertNull(resolver.resolve(null));
    }

    private static BankAccount bank(UUID clinicId, boolean active, BankAccountType type, OperationalAccountKind kind,
                                    String currency) {
        return BankAccount.builder().id(UUID.randomUUID()).clinicId(clinicId).active(active).accountType(type)
                .accountKind(kind).currency(currency).alias("Pruebas").accountLast4("1234").build();
    }
}
