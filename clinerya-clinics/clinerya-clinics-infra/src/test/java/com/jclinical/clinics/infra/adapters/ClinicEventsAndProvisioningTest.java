package com.jclinical.clinics.infra.adapters;

import com.jclinical.accounting.domain.model.BankAccount;
import com.jclinical.accounting.domain.model.OperationalAccountKind;
import com.jclinical.accounting.domain.ports.in.ManageOpeningBalancesUseCase;
import com.jclinical.clinics.domain.ports.in.OnboardClinicUseCase;
import com.jclinical.clinics.infra.adapters.in.events.UserEventsListener;
import com.jclinical.clinics.infra.adapters.out.accounting.DefaultPettyCashProvisioner;
import com.jclinical.clinics.infra.adapters.out.security.ClinicMembershipAdapter;
import com.jclinical.core.security.ClinicMembershipPort;
import com.jclinical.staff.domain.ports.in.ManageClinicStaffUseCase;
import com.jclinical.users.domain.model.events.UserEvents.UserEmailVerifiedEvent;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ClinicEventsAndProvisioningTest {

    @Test
    void handlesVerifiedUserByCreatingActivatingAndProvisioningClinic() {
        var onboard = mock(OnboardClinicUseCase.class);
        var provisioner = mock(DefaultPettyCashProvisioner.class);
        var listener = new UserEventsListener(onboard, provisioner);
        UUID owner = UUID.randomUUID();

        listener.handleUserEmailVerified(new UserEmailVerifiedEvent(owner, "ana@example.test", "Ana Pérez", "Clínica Norte"));

        var calls = org.mockito.Mockito.inOrder(onboard, provisioner);
        calls.verify(onboard).createPendingClinic(owner, "ana@example.test", "Ana Pérez", "Clínica Norte");
        calls.verify(onboard).activateClinic(owner);
        calls.verify(provisioner).ensureForOwner(owner);
    }

    @Test
    void ensuresDefaultPettyCashOnlyWhenNoExistingAccountIsPresent() {
        var opening = mock(ManageOpeningBalancesUseCase.class, CALLS_REAL_METHODS);
        var jdbc = mock(JdbcTemplate.class);
        var provisioner = new DefaultPettyCashProvisioner(opening, jdbc);
        UUID clinic = UUID.randomUUID();

        provisioner.ensureForClinic(null);
        verify(opening, never()).listBankAccounts(any());
        when(opening.listBankAccounts(clinic)).thenReturn(List.of());
        provisioner.ensureForClinic(clinic);
        var command = org.mockito.ArgumentCaptor.forClass(ManageOpeningBalancesUseCase.CreateBankAccountCommand.class);
        verify(opening).createBankAccount(eq(null), eq(clinic), command.capture());
        assertTrue(command.getValue().alias().contains("Caja chica"));
        assertEquals(OperationalAccountKind.PETTY_CASH, command.getValue().accountKind());

        when(opening.listBankAccounts(clinic)).thenReturn(List.of(BankAccount.builder()
                .accountKind(OperationalAccountKind.PETTY_CASH).build()));
        provisioner.ensureForClinic(clinic);
        verify(opening, org.mockito.Mockito.times(1)).createBankAccount(eq(null), eq(clinic), any());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void provisionsClinicsForOwnerAndAtApplicationStartup() {
        var opening = mock(ManageOpeningBalancesUseCase.class, CALLS_REAL_METHODS);
        var jdbc = mock(JdbcTemplate.class);
        var provisioner = new DefaultPettyCashProvisioner(opening, jdbc);
        UUID owner = UUID.randomUUID();
        UUID clinic = UUID.randomUUID();
        when(jdbc.query(anyString(), any(RowMapper.class), eq(owner))).thenReturn(List.of(clinic));
        when(jdbc.query(anyString(), any(RowMapper.class))).thenReturn(List.of(clinic));
        when(opening.listBankAccounts(clinic)).thenReturn(List.of(BankAccount.builder().build()));

        provisioner.ensureForOwner(null);
        provisioner.ensureForOwner(owner);
        provisioner.provisionExistingClinics();

        verify(opening, org.mockito.Mockito.times(2)).listBankAccounts(clinic);
        verify(jdbc).query(anyString(), any(RowMapper.class), eq(owner));
        verify(jdbc).query(anyString(), any(RowMapper.class));
    }

    @Test
    void checksActiveClinicMembershipThroughStaffDirectory() {
        var staff = mock(ManageClinicStaffUseCase.class);
        ClinicMembershipPort adapter = new ClinicMembershipAdapter(staff);
        UUID user = UUID.randomUUID();
        UUID clinic = UUID.randomUUID();
        when(staff.getActiveStaffByUserAndClinic(user, clinic)).thenReturn(Optional.of(
                new ManageClinicStaffUseCase.StaffSummary(UUID.randomUUID(), clinic, user, null, "Ana")));
        assertTrue(adapter.isActiveStaffMember(user, clinic));
        when(staff.getActiveStaffByUserAndClinic(user, clinic)).thenReturn(Optional.empty());
        assertFalse(adapter.isActiveStaffMember(user, clinic));
        verify(staff, org.mockito.Mockito.times(2)).getActiveStaffByUserAndClinic(user, clinic);
    }
}
