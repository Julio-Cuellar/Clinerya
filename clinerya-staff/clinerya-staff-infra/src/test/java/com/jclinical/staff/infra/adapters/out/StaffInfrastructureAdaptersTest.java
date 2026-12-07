package com.jclinical.staff.infra.adapters.out;

import com.jclinical.accounting.domain.model.BankAccount;
import com.jclinical.accounting.domain.model.BankAccountType;
import com.jclinical.accounting.domain.model.JournalEntry;
import com.jclinical.accounting.domain.ports.in.ManageJournalUseCase;
import com.jclinical.accounting.domain.ports.in.ManageOpeningBalancesUseCase;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.staff.domain.model.ClinicStaff;
import com.jclinical.staff.domain.model.DoctorCredentialStatus;
import com.jclinical.staff.domain.model.DoctorProfile;
import com.jclinical.staff.domain.model.StaffPermissionOverrideState;
import com.jclinical.staff.domain.model.StaffRole;
import com.jclinical.staff.domain.ports.in.ManageClinicStaffUseCase;
import com.jclinical.staff.domain.ports.in.ManageStaffOperationsUseCase;
import com.jclinical.staff.domain.ports.out.*;
import com.jclinical.staff.infra.adapters.out.crossmodule.PayrollAccountingAdapter;
import com.jclinical.staff.infra.config.StaffDomainConfig;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StaffInfrastructureAdaptersTest {

    @Test
    void domainConfigCreatesServicesAndMapsStaffAndDoctorEntities() {
        StaffDomainConfig config = new StaffDomainConfig();
        ClinicStaffRepositoryPort staffRepository = mock(ClinicStaffRepositoryPort.class);
        DoctorProfileRepositoryPort doctorRepository = mock(DoctorProfileRepositoryPort.class);
        UserDirectoryPort users = mock(UserDirectoryPort.class);
        ClinicStaffInvitationRepositoryPort invitations = mock(ClinicStaffInvitationRepositoryPort.class);
        StaffPermissionOverrideRepositoryPort overrides = mock(StaffPermissionOverrideRepositoryPort.class);
        StaffInvitationNotifierPort notifier = mock(StaffInvitationNotifierPort.class);
        StaffAttendanceRepositoryPort attendance = mock(StaffAttendanceRepositoryPort.class);
        StaffActivityRepositoryPort activity = mock(StaffActivityRepositoryPort.class);
        StaffPayrollPeriodRepositoryPort periods = mock(StaffPayrollPeriodRepositoryPort.class);
        StaffPayrollLineRepositoryPort lines = mock(StaffPayrollLineRepositoryPort.class);
        PayrollAccountingPort payroll = mock(PayrollAccountingPort.class);
        com.jclinical.core.security.StaffPermissionCheckerPort checker = mock(com.jclinical.core.security.StaffPermissionCheckerPort.class);
        StaffCompensationRepositoryPort compensation = mock(StaffCompensationRepositoryPort.class);

        ManageClinicStaffUseCase staffUseCase = config.manageClinicStaffUseCase(
                staffRepository, doctorRepository, users, invitations, overrides, notifier,
                mock(com.jclinical.core.plan.ClinicPlanEntitlementPort.class),
                mock(com.jclinical.core.plan.ClinicOwnerPort.class));
        ManageStaffOperationsUseCase operations = config.manageStaffOperationsUseCase(staffRepository, attendance,
                activity, periods, lines, payroll, checker, compensation);
        assertNotNull(staffUseCase);
        assertNotNull(operations);

        UUID id = UUID.randomUUID();
        ClinicStaff clinicStaff = ClinicStaff.builder().id(id).clinicId(UUID.randomUUID()).userId(UUID.randomUUID())
                .role(StaffRole.DOCTOR).employeeCode("D-1").active(true).build();
        var staffMapper = config.clinicStaffMapper();
        ClinicStaffEntity staffEntity = staffMapper.toEntity(clinicStaff);
        assertEquals("DOCTOR", staffEntity.getRole());
        assertEquals(StaffRole.DOCTOR, staffMapper.toDomain(staffEntity).getRole());
        assertNull(config.clinicStaffMapper().toEntity(null));
        assertNull(config.clinicStaffMapper().toDomain(null));
        assertNull(staffMapper.toDomain(ClinicStaffEntity.builder().role(null).build()).getRole());

        DoctorProfile doctor = DoctorProfile.builder().id(id).clinicId(UUID.randomUUID()).clinicStaffId(UUID.randomUUID())
                .cedulaProfesional("CED-1").especialidad("Odontología").credentialStatus(DoctorCredentialStatus.ACTIVO).build();
        var doctorMapper = config.doctorProfileMapper();
        DoctorProfileEntity doctorEntity = doctorMapper.toEntity(doctor);
        assertEquals("ACTIVO", doctorEntity.getCredentialStatus());
        assertEquals(DoctorCredentialStatus.ACTIVO, doctorMapper.toDomain(doctorEntity).getCredentialStatus());
        assertNull(doctorMapper.toEntity(null));
        assertNull(doctorMapper.toDomain(null));
        assertNull(doctorMapper.toDomain(DoctorProfileEntity.builder().credentialStatus(null).build()).getCredentialStatus());
    }

    @Test
    void permissionAdapterRejectsIncompleteIdentityAndChecksActiveStaffOverrides() {
        ClinicStaffRepositoryPort staffRepository = mock(ClinicStaffRepositoryPort.class);
        ManageClinicStaffUseCase staffUseCase = mock(ManageClinicStaffUseCase.class);
        StaffPermissionCheckerAdapter checker = new StaffPermissionCheckerAdapter(staffRepository, staffUseCase);
        UUID clinicId = UUID.randomUUID(), userId = UUID.randomUUID(), staffId = UUID.randomUUID();
        assertFalse(checker.hasPermission(null, userId, StaffPermission.VIEW_PATIENTS));
        assertFalse(checker.hasPermission(clinicId, null, StaffPermission.VIEW_PATIENTS));
        assertFalse(checker.hasPermission(clinicId, userId, null));

        ClinicStaff inactive = ClinicStaff.builder().id(staffId).active(false).build();
        when(staffRepository.findByClinicIdAndUserId(clinicId, userId)).thenReturn(Optional.of(inactive));
        assertFalse(checker.hasPermission(clinicId, userId, StaffPermission.VIEW_PATIENTS));
        ClinicStaff active = ClinicStaff.builder().id(staffId).active(true).build();
        when(staffRepository.findByClinicIdAndUserId(clinicId, userId)).thenReturn(Optional.of(active));
        when(staffUseCase.getPermissions(clinicId, staffId)).thenReturn(new ManageClinicStaffUseCase.PermissionSummary(
                staffId, StaffRole.ASSISTANT, List.of(
                new ManageClinicStaffUseCase.PermissionItem(StaffPermission.VIEW_PATIENTS,
                        StaffPermissionOverrideState.GRANTED, true),
                new ManageClinicStaffUseCase.PermissionItem(StaffPermission.MANAGE_AGENDA,
                        StaffPermissionOverrideState.REVOKED, false))));

        assertTrue(checker.hasPermission(clinicId, userId, StaffPermission.VIEW_PATIENTS));
        assertFalse(checker.hasPermission(clinicId, userId, StaffPermission.MANAGE_AGENDA));
    }

    @Test
    void payrollAdapterValidatesDebitAccountAndMapsJournalResult() {
        ManageOpeningBalancesUseCase balances = mock(ManageOpeningBalancesUseCase.class);
        ManageJournalUseCase journal = mock(ManageJournalUseCase.class);
        PayrollAccountingAdapter adapter = new PayrollAccountingAdapter(balances, journal);
        UUID clinicId = UUID.randomUUID(), periodId = UUID.randomUUID(), accountId = UUID.randomUUID();
        BankAccount credit = BankAccount.builder().id(UUID.randomUUID()).accountType(BankAccountType.CREDIT).active(true).build();
        BankAccount inactive = BankAccount.builder().id(UUID.randomUUID()).accountType(BankAccountType.DEBIT).active(false).build();
        BankAccount debit = BankAccount.builder().id(accountId).accountType(BankAccountType.DEBIT).accountCode("1020")
                .bankName("Banco Demo").accountLast4("1234").active(true).build();
        when(balances.listBankAccounts(clinicId)).thenReturn(List.of(credit, inactive, debit));
        JournalEntry entry = JournalEntry.builder().id(UUID.randomUUID()).build();
        when(journal.recordPayrollPayment(any())).thenReturn(Optional.of(entry));

        var payment = adapter.registerPayrollPayment(clinicId, periodId, accountId, bd("100"), bd("90"), bd("10"),
                LocalDate.of(2026, 5, 1));
        assertEquals(entry.getId(), payment.journalEntryId());
        verify(journal).recordPayrollPayment(any());

        assertThrows(IllegalArgumentException.class, () -> adapter.registerPayrollPayment(
                clinicId, periodId, UUID.randomUUID(), bd("100"), bd("90"), bd("10"), LocalDate.now()));
        when(balances.listBankAccounts(clinicId)).thenReturn(List.of(debit));
        when(journal.recordPayrollPayment(any())).thenReturn(Optional.empty());
        assertThrows(IllegalStateException.class, () -> adapter.registerPayrollPayment(
                clinicId, periodId, accountId, bd("100"), bd("90"), bd("10"), LocalDate.now()));
    }

    private BigDecimal bd(String value) {
        return new BigDecimal(value);
    }
}
