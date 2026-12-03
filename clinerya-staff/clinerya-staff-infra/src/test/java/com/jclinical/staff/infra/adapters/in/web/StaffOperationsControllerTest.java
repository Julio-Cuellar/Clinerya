package com.jclinical.staff.infra.adapters.in.web;

import com.jclinical.staff.domain.model.ClinicStaff;
import com.jclinical.staff.domain.model.StaffActivityType;
import com.jclinical.staff.domain.model.StaffAttendanceEntry;
import com.jclinical.staff.domain.model.StaffAttendanceStatus;
import com.jclinical.staff.domain.model.StaffRole;
import com.jclinical.staff.domain.ports.in.ManageStaffOperationsUseCase;
import com.jclinical.staff.domain.ports.out.ClinicStaffRepositoryPort;
import com.jclinical.staff.domain.ports.out.StaffAttendanceRepositoryPort;
import com.jclinical.staff.domain.ports.out.UserDirectoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StaffOperationsControllerTest {

    @Mock ManageStaffOperationsUseCase operations;
    @Mock ClinicStaffRepositoryPort clinicStaff;
    @Mock StaffAttendanceRepositoryPort attendance;
    @Mock UserDirectoryPort users;
    @Mock Principal principal;

    private StaffOperationsController controller;
    private UUID clinicId;
    private UUID staffId;
    private UUID userId;
    private UUID periodId;

    @BeforeEach
    void setUp() {
        controller = new StaffOperationsController(operations, clinicStaff, attendance, users);
        clinicId = UUID.randomUUID();
        staffId = UUID.randomUUID();
        userId = UUID.randomUUID();
        periodId = UUID.randomUUID();
        when(principal.getName()).thenReturn("staff@example.test");
        when(users.findByEmail("staff@example.test"))
                .thenReturn(Optional.of(new UserDirectoryPort.UserSummary(userId, "Staff", "staff@example.test")));
    }

    @Test
    void clocksAttendanceOnlyForCurrentActiveStaffAndChecksClinicOwnership() {
        when(clinicStaff.findByClinicIdAndUserId(clinicId, userId)).thenReturn(Optional.of(ClinicStaff.builder()
                .id(staffId).clinicId(clinicId).userId(userId).role(StaffRole.DOCTOR).active(true).build()));
        ManageStaffOperationsUseCase.AttendanceSummary summary = new ManageStaffOperationsUseCase.AttendanceSummary(
                UUID.randomUUID(), clinicId, staffId, LocalDate.now(), LocalDateTime.now(), null, StaffAttendanceStatus.OPEN, null);
        when(operations.clockIn(clinicId, staffId, null, null)).thenReturn(summary);
        assertEquals(HttpStatus.CREATED, controller.clockIn(clinicId, new StaffOperationsController.ClockInRequest(staffId, null, null), principal).getStatusCode());

        UUID attendanceId = UUID.randomUUID();
        when(attendance.findById(attendanceId)).thenReturn(Optional.of(StaffAttendanceEntry.builder()
                .id(attendanceId).clinicId(clinicId).staffId(staffId).status(StaffAttendanceStatus.OPEN).build()));
        when(operations.clockOut(clinicId, attendanceId, null, "fin turno")).thenReturn(summary);
        assertEquals(HttpStatus.OK, controller.clockOut(clinicId, attendanceId,
                new StaffOperationsController.ClockOutRequest(null, "fin turno"), principal).getStatusCode());
        assertEquals(0, controller.listAttendance(clinicId, staffId, LocalDate.now(), null, principal).getBody().size());

        UUID otherClinic = UUID.randomUUID();
        when(attendance.findById(attendanceId)).thenReturn(Optional.of(StaffAttendanceEntry.builder()
                .id(attendanceId).clinicId(otherClinic).staffId(staffId).build()));
        assertThrows(IllegalArgumentException.class, () -> controller.clockOut(clinicId, attendanceId,
                new StaffOperationsController.ClockOutRequest(null, null), principal));
        assertThrows(IllegalArgumentException.class, () -> controller.clockOut(clinicId, UUID.randomUUID(),
                new StaffOperationsController.ClockOutRequest(null, null), principal));
        assertThrows(IllegalArgumentException.class, () -> controller.clockIn(clinicId,
                new StaffOperationsController.ClockInRequest(null, null, null), principal));
        when(clinicStaff.findByClinicIdAndUserId(clinicId, userId)).thenReturn(Optional.empty());
        assertThrows(IllegalStateException.class, () -> controller.clockIn(clinicId,
                new StaffOperationsController.ClockInRequest(staffId, null, null), principal));
    }

    @Test
    void recordsAndFiltersActivitiesWithOptionalType() {
        ManageStaffOperationsUseCase.ActivitySummary activity = new ManageStaffOperationsUseCase.ActivitySummary(
                UUID.randomUUID(), clinicId, staffId, StaffActivityType.TREATMENT, "visit", UUID.randomUUID(),
                "procedure", new BigDecimal("500"), LocalDateTime.now());
        when(operations.recordActivity(clinicId, userId, staffId, StaffActivityType.TREATMENT, "visit",
                activity.referenceId(), "procedure", new BigDecimal("500"), activity.occurredAt())).thenReturn(activity);
        var recorded = controller.recordActivity(clinicId, new StaffOperationsController.ActivityRequest(staffId,
                " treatment ", "visit", activity.referenceId(), "procedure", new BigDecimal("500"), activity.occurredAt()), principal);
        assertEquals(HttpStatus.CREATED, recorded.getStatusCode());
        when(operations.listActivities(clinicId, userId, staffId, StaffActivityType.TREATMENT, null, null)).thenReturn(List.of(activity));
        when(operations.listActivities(clinicId, userId, null, null, null, null)).thenReturn(List.of());
        assertEquals(1, controller.listActivities(clinicId, staffId, " treatment ", null, null, principal).getBody().size());
        assertEquals(0, controller.listActivities(clinicId, null, " ", null, null, principal).getBody().size());
        assertThrows(IllegalArgumentException.class, () -> controller.recordActivity(clinicId,
                new StaffOperationsController.ActivityRequest(staffId, "unknown", null, null, null, null, null), principal));
        assertThrows(IllegalArgumentException.class, () -> controller.listActivities(clinicId, null, "bad", null, null, principal));
    }

    @Test
    void managesPayrollPeriodsLinesCommissionsAndPayments() {
        ManageStaffOperationsUseCase.PayrollPeriodSummary period = new ManageStaffOperationsUseCase.PayrollPeriodSummary(
                periodId, clinicId, "Julio", LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 15), null, null,
                BigDecimal.ZERO, BigDecimal.ZERO, null, null, null, null);
        ManageStaffOperationsUseCase.PayrollLineSummary line = new ManageStaffOperationsUseCase.PayrollLineSummary(
                UUID.randomUUID(), clinicId, periodId, staffId, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ONE, null);
        when(operations.createPayrollPeriod(clinicId, userId, "Julio", period.periodStart(), period.periodEnd())).thenReturn(period);
        when(operations.listPayrollPeriods(clinicId)).thenReturn(List.of(period));
        when(operations.upsertPayrollLine(clinicId, userId, periodId, staffId, BigDecimal.ONE, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, null)).thenReturn(line);
        when(operations.deletePayrollLine(clinicId, userId, periodId, staffId)).thenReturn(period);
        when(operations.listPayrollLines(clinicId, periodId)).thenReturn(List.of(line));
        when(operations.generatePayrollLines(clinicId, userId, periodId, ManageStaffOperationsUseCase.PayrollLineSource.PREVIOUS_PERIOD)).thenReturn(List.of(line));
        when(operations.previewPeriodCommissions(clinicId, userId, periodId)).thenReturn(List.of());
        when(operations.applyPeriodCommissions(clinicId, userId, periodId)).thenReturn(List.of(line));
        when(operations.closePayrollPeriod(clinicId, userId, periodId)).thenReturn(period);
        when(operations.payPayrollPeriod(clinicId, userId, periodId, staffId, LocalDate.now())).thenReturn(period);

        assertEquals(HttpStatus.CREATED, controller.createPayrollPeriod(clinicId,
                new StaffOperationsController.PayrollPeriodRequest("Julio", period.periodStart(), period.periodEnd()), principal).getStatusCode());
        assertEquals(1, controller.listPayrollPeriods(clinicId).getBody().size());
        assertEquals(HttpStatus.OK, controller.upsertPayrollLine(clinicId, periodId, staffId,
                new StaffOperationsController.PayrollLineRequest(BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, null), principal).getStatusCode());
        assertEquals(period, controller.deletePayrollLine(clinicId, periodId, staffId, principal).getBody());
        assertEquals(1, controller.listPayrollLines(clinicId, periodId).getBody().size());
        assertEquals(1, controller.generatePayrollLines(clinicId, periodId, " previous_period ", principal).getBody().size());
        assertThrows(IllegalArgumentException.class, () -> controller.generatePayrollLines(clinicId, periodId, "BAD", principal));
        assertEquals(0, controller.previewPeriodCommissions(clinicId, periodId, principal).getBody().size());
        assertEquals(1, controller.applyPeriodCommissions(clinicId, periodId, principal).getBody().size());
        assertEquals(period, controller.closePayrollPeriod(clinicId, periodId, principal).getBody());
        assertEquals(period, controller.payPayrollPeriod(clinicId, periodId,
                new StaffOperationsController.PayrollPaymentRequest(staffId, LocalDate.now()), principal).getBody());
        verify(operations).generatePayrollLines(clinicId, userId, periodId, ManageStaffOperationsUseCase.PayrollLineSource.PREVIOUS_PERIOD);
    }
}
