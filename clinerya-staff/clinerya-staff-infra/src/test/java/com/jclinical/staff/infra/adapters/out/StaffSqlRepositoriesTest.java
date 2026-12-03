package com.jclinical.staff.infra.adapters.out;

import com.jclinical.core.security.StaffPermission;
import com.jclinical.staff.domain.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StaffSqlRepositoriesTest {
    @Mock SpringDataClinicStaffInvitationRepository invitationRows;
    @Mock SpringDataClinicStaffRepository staffRows;
    @Mock ClinicStaffMapper staffMapper;
    @Mock SpringDataDoctorProfileRepository doctorRows;
    @Mock DoctorProfileMapper doctorMapper;
    @Mock SpringDataStaffActivityRepository activityRows;
    @Mock SpringDataStaffAttendanceRepository attendanceRows;
    @Mock SpringDataStaffCompensationRepository compensationRows;
    @Mock SpringDataStaffInvitationCompensationRepository invitationCompRows;
    @Mock SpringDataStaffPayrollLineRepository payrollLineRows;
    @Mock SpringDataStaffPayrollPeriodRepository payrollPeriodRows;
    @Mock SpringDataStaffPermissionOverrideRepository overrideRows;

    @Test
    void invitationStaffAndDoctorRepositoriesMapAndFindTheirRecords() {
        UUID clinic = UUID.randomUUID(), staffId = UUID.randomUUID(), user = UUID.randomUUID();
        SqlClinicStaffInvitationRepository invitations = new SqlClinicStaffInvitationRepository(invitationRows);
        ClinicStaffInvitation invitation = ClinicStaffInvitation.builder().id(UUID.randomUUID()).clinicId(clinic)
                .email("doctor@example.test").role(StaffRole.DOCTOR).token("invite").used(false)
                .expiresAt(LocalDateTime.now().plusDays(1)).build();
        when(invitationRows.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(invitationRows.findByTokenAndUsedFalse("invite")).thenAnswer(invocation -> Optional.of(
                ClinicStaffInvitationEntity.builder().id(invitation.getId()).clinicId(clinic).email(invitation.getEmail())
                        .role("DOCTOR").token("invite").expiresAt(invitation.getExpiresAt()).build()));
        when(invitationRows.findByClinicIdAndUsedFalse(clinic)).thenReturn(List.of(
                ClinicStaffInvitationEntity.builder().email("doctor@example.test").role("DOCTOR").token("invite").build()));
        when(invitationRows.findByClinicIdAndEmailAndUsedFalse(clinic, invitation.getEmail())).thenReturn(Optional.empty());
        assertEquals(invitation.getId(), invitations.save(invitation).getId());
        assertEquals(StaffRole.DOCTOR, invitations.findByTokenAndUsedFalse("invite").orElseThrow().getRole());
        assertEquals(1, invitations.findByClinicIdAndUsedFalse(clinic).size());
        assertTrue(invitations.findByClinicIdAndEmailAndUsedFalse(clinic, invitation.getEmail()).isEmpty());

        SqlClinicStaffRepository staff = new SqlClinicStaffRepository(staffRows, staffMapper);
        ClinicStaff staffDomain = ClinicStaff.builder().id(staffId).clinicId(clinic).userId(user).role(StaffRole.DOCTOR).build();
        ClinicStaffEntity staffEntity = ClinicStaffEntity.builder().id(staffId).build();
        when(staffMapper.toEntity(staffDomain)).thenReturn(staffEntity);
        when(staffRows.save(staffEntity)).thenReturn(staffEntity);
        when(staffMapper.toDomain(staffEntity)).thenReturn(staffDomain);
        when(staffRows.findById(staffId)).thenReturn(Optional.of(staffEntity));
        when(staffRows.findByClinicIdAndUserId(clinic, user)).thenReturn(Optional.of(staffEntity));
        when(staffRows.findByClinicId(clinic)).thenReturn(List.of(staffEntity));
        when(staffRows.findByUserId(user)).thenReturn(List.of(staffEntity));
        assertEquals(staffDomain, staff.save(staffDomain));
        assertEquals(Optional.of(staffDomain), staff.findById(staffId));
        assertEquals(Optional.of(staffDomain), staff.findByClinicIdAndUserId(clinic, user));
        assertEquals(List.of(staffDomain), staff.findByClinicId(clinic));
        assertEquals(List.of(staffDomain), staff.findByUserId(user));

        SqlDoctorProfileRepository doctors = new SqlDoctorProfileRepository(doctorRows, doctorMapper);
        DoctorProfile profile = DoctorProfile.builder().id(UUID.randomUUID()).clinicStaffId(staffId)
                .credentialStatus(DoctorCredentialStatus.EN_TRAMITE).build();
        DoctorProfileEntity profileEntity = DoctorProfileEntity.builder().id(profile.getId()).build();
        when(doctorMapper.toEntity(profile)).thenReturn(profileEntity);
        when(doctorRows.save(profileEntity)).thenReturn(profileEntity);
        when(doctorMapper.toDomain(profileEntity)).thenReturn(profile);
        when(doctorRows.findByClinicStaffId(staffId)).thenReturn(Optional.of(profileEntity));
        assertEquals(profile, doctors.save(profile));
        assertEquals(Optional.of(profile), doctors.findByClinicStaffId(staffId));
    }

    @Test
    void activityAndAttendanceRepositoriesMapWritesAndAllQueryVariants() {
        UUID clinic = UUID.randomUUID(), staff = UUID.randomUUID();
        LocalDateTime from = LocalDateTime.now().minusDays(1), to = LocalDateTime.now();
        SqlStaffActivityRepository activities = new SqlStaffActivityRepository(activityRows);
        StaffActivityLog activity = StaffActivityLog.builder().id(UUID.randomUUID()).clinicId(clinic).staffId(staff)
                .type(StaffActivityType.TREATMENT).description("Consulta").occurredAt(to).build();
        when(activityRows.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(activityRows.findByClinicIdAndOccurredAtBetweenOrderByOccurredAtDesc(clinic, from, to)).thenReturn(List.of(activityRows(activity)));
        when(activityRows.findByClinicIdAndStaffIdAndOccurredAtBetweenOrderByOccurredAtDesc(clinic, staff, from, to)).thenReturn(List.of(activityRows(activity)));
        when(activityRows.findByClinicIdAndTypeAndOccurredAtBetweenOrderByOccurredAtDesc(clinic, StaffActivityType.TREATMENT, from, to)).thenReturn(List.of(activityRows(activity)));
        assertEquals(activity.getId(), activities.save(activity).getId());
        assertEquals(1, activities.findByClinicIdAndOccurredAtBetween(clinic, from, to).size());
        assertEquals(staff, activities.findByClinicIdAndStaffIdAndOccurredAtBetween(clinic, staff, from, to).get(0).getStaffId());
        assertEquals(StaffActivityType.TREATMENT, activities.findByClinicIdAndTypeAndOccurredAtBetween(
                clinic, StaffActivityType.TREATMENT, from, to).get(0).getType());

        SqlStaffAttendanceRepository attendance = new SqlStaffAttendanceRepository(attendanceRows);
        LocalDate date = LocalDate.now();
        StaffAttendanceEntry entry = StaffAttendanceEntry.builder().id(UUID.randomUUID()).clinicId(clinic).staffId(staff)
                .workDate(date).status(StaffAttendanceStatus.OPEN).build();
        when(attendanceRows.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(attendanceRows.findById(entry.getId())).thenAnswer(invocation -> Optional.of(attendanceRows(entry)));
        when(attendanceRows.findByClinicIdAndStaffIdAndStatus(clinic, staff, StaffAttendanceStatus.OPEN))
                .thenAnswer(invocation -> Optional.of(attendanceRows(entry)));
        when(attendanceRows.findByClinicIdAndWorkDateBetweenOrderByWorkDateDescClockInAtDesc(clinic, date, date))
                .thenAnswer(invocation -> List.of(attendanceRows(entry)));
        assertEquals(entry.getId(), attendance.save(entry).getId());
        assertEquals(Optional.of(entry.getId()), attendance.findById(entry.getId()).map(StaffAttendanceEntry::getId));
        assertEquals(StaffAttendanceStatus.OPEN, attendance.findOpenByStaffId(clinic, staff).orElseThrow().getStatus());
        assertEquals(1, attendance.findByClinicIdAndWorkDateBetween(clinic, date, date).size());
    }

    @Test
    void compensationAndInvitationCompensationPersistEnumsAndDelete() {
        UUID staff = UUID.randomUUID(), clinic = UUID.randomUUID(), invitation = UUID.randomUUID();
        SqlStaffCompensationRepository compensationRepository = new SqlStaffCompensationRepository(compensationRows);
        StaffCompensation compensation = StaffCompensation.builder().staffId(staff).clinicId(clinic).baseSalary(bd("1000"))
                .payFrequency(StaffPayFrequency.MONTHLY).paymentMethod(StaffPaymentMethod.CASH).build();
        when(compensationRows.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(compensationRows.findById(staff)).thenAnswer(invocation -> Optional.of(compensationEntity(compensation)));
        when(compensationRows.findByClinicId(clinic)).thenAnswer(invocation -> List.of(compensationEntity(compensation)));
        assertEquals(StaffPayFrequency.MONTHLY, compensationRepository.save(compensation).getPayFrequency());
        assertEquals(Optional.of(StaffPaymentMethod.CASH), compensationRepository.findByStaffId(staff).map(StaffCompensation::getPaymentMethod));
        assertEquals(1, compensationRepository.findByClinicId(clinic).size());

        SqlStaffInvitationCompensationRepository invitationRepository = new SqlStaffInvitationCompensationRepository(invitationCompRows);
        StaffInvitationCompensation captured = StaffInvitationCompensation.builder().invitationId(invitation).clinicId(clinic)
                .baseSalary(bd("800")).payFrequency(null).paymentMethod(null).build();
        when(invitationCompRows.save(any())).thenAnswer(invocationArg -> invocationArg.getArgument(0));
        when(invitationCompRows.findById(invitation)).thenAnswer(invocationArg -> Optional.of(invitationCompEntity(captured)));
        invitationRepository.save(captured);
        assertEquals(Optional.of(StaffPayFrequency.BIWEEKLY), invitationRepository.findByInvitationId(invitation)
                .map(StaffInvitationCompensation::getPayFrequency));
        invitationRepository.deleteByInvitationId(invitation);
        verify(invitationCompRows).deleteById(invitation);
    }

    @Test
    void payrollLinePeriodAndPermissionRepositoriesMapAndDelegateOperations() {
        UUID clinic = UUID.randomUUID(), periodId = UUID.randomUUID(), staffId = UUID.randomUUID();
        SqlStaffPayrollLineRepository lines = new SqlStaffPayrollLineRepository(payrollLineRows);
        StaffPayrollLine line = StaffPayrollLine.builder().id(UUID.randomUUID()).clinicId(clinic).payrollPeriodId(periodId)
                .staffId(staffId).baseSalary(bd("100")).grossAmount(bd("120")).netAmount(bd("110")).build();
        when(payrollLineRows.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(payrollLineRows.findByPayrollPeriodIdAndStaffId(periodId, staffId)).thenAnswer(invocation -> Optional.of(payrollLineEntity(line)));
        when(payrollLineRows.findByPayrollPeriodIdOrderByStaffId(periodId)).thenAnswer(invocation -> List.of(payrollLineEntity(line)));
        assertEquals(line.getId(), lines.save(line).getId());
        assertEquals(Optional.of(line.getId()), lines.findByPeriodIdAndStaffId(periodId, staffId).map(StaffPayrollLine::getId));
        assertEquals(1, lines.findByPeriodId(periodId).size());
        lines.deleteById(line.getId());
        verify(payrollLineRows).deleteById(line.getId());

        SqlStaffPayrollPeriodRepository periods = new SqlStaffPayrollPeriodRepository(payrollPeriodRows);
        StaffPayrollPeriod payrollPeriod = StaffPayrollPeriod.builder().id(periodId).clinicId(clinic).name("Quincena")
                .periodStart(LocalDate.now().minusDays(14)).periodEnd(LocalDate.now()).status(StaffPayrollPeriodStatus.DRAFT)
                .paymentStatus(StaffPayrollPaymentStatus.UNPAID).grossAmount(bd("100")).netAmount(bd("90")).build();
        when(payrollPeriodRows.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(payrollPeriodRows.findById(periodId)).thenAnswer(invocation -> Optional.of(payrollPeriodEntity(payrollPeriod)));
        when(payrollPeriodRows.findByClinicIdOrderByPeriodStartDesc(clinic)).thenAnswer(invocation -> List.of(payrollPeriodEntity(payrollPeriod)));
        assertEquals(payrollPeriod.getName(), periods.save(payrollPeriod).getName());
        assertEquals(StaffPayrollPeriodStatus.DRAFT, periods.findById(periodId).orElseThrow().getStatus());
        assertEquals(1, periods.findByClinicId(clinic).size());

        SqlStaffPermissionOverrideRepository overrides = new SqlStaffPermissionOverrideRepository(overrideRows);
        StaffPermissionOverride override = StaffPermissionOverride.builder().id(UUID.randomUUID()).clinicId(clinic)
                .staffId(staffId).permission(StaffPermission.VIEW_PATIENTS).state(StaffPermissionOverrideState.GRANTED).build();
        when(overrideRows.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(overrideRows.findByClinicIdAndStaffId(clinic, staffId)).thenAnswer(invocation -> List.of(overrideEntity(override)));
        when(overrideRows.findByClinicIdAndStaffIdAndPermissionCode(clinic, staffId, "VIEW_PATIENTS"))
                .thenAnswer(invocation -> Optional.of(overrideEntity(override)));
        assertEquals(StaffPermissionOverrideState.GRANTED, overrides.save(override).getState());
        assertEquals(1, overrides.findByClinicIdAndStaffId(clinic, staffId).size());
        assertEquals(Optional.of(StaffPermission.VIEW_PATIENTS), overrides.findByClinicIdAndStaffIdAndPermission(
                clinic, staffId, StaffPermission.VIEW_PATIENTS).map(StaffPermissionOverride::getPermission));
        overrides.delete(override);
        verify(overrideRows).deleteById(override.getId());
    }

    private StaffActivityLogEntity activityRows(StaffActivityLog value) {
        return StaffActivityLogEntity.builder().id(value.getId()).clinicId(value.getClinicId()).staffId(value.getStaffId())
                .type(value.getType()).description(value.getDescription()).occurredAt(value.getOccurredAt()).build();
    }

    private StaffAttendanceEntryEntity attendanceRows(StaffAttendanceEntry value) {
        return StaffAttendanceEntryEntity.builder().id(value.getId()).clinicId(value.getClinicId()).staffId(value.getStaffId())
                .workDate(value.getWorkDate()).status(value.getStatus()).build();
    }

    private StaffCompensationEntity compensationEntity(StaffCompensation value) {
        return StaffCompensationEntity.builder().staffId(value.getStaffId()).clinicId(value.getClinicId())
                .baseSalary(value.getBaseSalary()).payFrequency(value.getPayFrequency().name())
                .paymentMethod(value.getPaymentMethod().name()).build();
    }

    private StaffInvitationCompensationEntity invitationCompEntity(StaffInvitationCompensation value) {
        return StaffInvitationCompensationEntity.builder().invitationId(value.getInvitationId()).clinicId(value.getClinicId())
                .baseSalary(value.getBaseSalary())
                .payFrequency(value.getPayFrequency() == null ? StaffPayFrequency.BIWEEKLY.name() : value.getPayFrequency().name())
                .paymentMethod(value.getPaymentMethod() == null ? StaffPaymentMethod.BANK_TRANSFER.name() : value.getPaymentMethod().name())
                .build();
    }

    private StaffPayrollLineEntity payrollLineEntity(StaffPayrollLine value) {
        return StaffPayrollLineEntity.builder().id(value.getId()).clinicId(value.getClinicId())
                .payrollPeriodId(value.getPayrollPeriodId()).staffId(value.getStaffId()).baseSalary(value.getBaseSalary())
                .grossAmount(value.getGrossAmount()).netAmount(value.getNetAmount()).build();
    }

    private StaffPayrollPeriodEntity payrollPeriodEntity(StaffPayrollPeriod value) {
        return StaffPayrollPeriodEntity.builder().id(value.getId()).clinicId(value.getClinicId()).name(value.getName())
                .periodStart(value.getPeriodStart()).periodEnd(value.getPeriodEnd()).status(value.getStatus())
                .paymentStatus(value.getPaymentStatus()).grossAmount(value.getGrossAmount()).netAmount(value.getNetAmount()).build();
    }

    private StaffPermissionOverrideEntity overrideEntity(StaffPermissionOverride value) {
        return StaffPermissionOverrideEntity.builder().id(value.getId()).clinicId(value.getClinicId()).staffId(value.getStaffId())
                .permissionCode(value.getPermission().name()).state(StaffPermissionOverrideEntity.OverrideState.valueOf(value.getState().name())).build();
    }

    private BigDecimal bd(String value) {
        return new BigDecimal(value);
    }
}
