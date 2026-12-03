package com.jclinical.cash.infra.adapters.out.crossmodule;

import com.jclinical.accounting.domain.model.BankAccount;
import com.jclinical.accounting.domain.model.BankAccountType;
import com.jclinical.accounting.domain.model.OperationalAccountKind;
import com.jclinical.accounting.domain.ports.in.ManageOpeningBalancesUseCase;
import com.jclinical.agenda.domain.model.Appointment;
import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase;
import com.jclinical.patients.domain.model.Patient;
import com.jclinical.patients.domain.ports.in.GetPatientUseCase;
import com.jclinical.staff.domain.ports.in.ManageClinicStaffUseCase;
import com.jclinical.treatments.domain.model.Quotation;
import com.jclinical.treatments.domain.model.QuotationItem;
import com.jclinical.treatments.domain.model.QuotationStatus;
import com.jclinical.treatments.domain.ports.in.QuotationLookupUseCase;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CashCrossModuleAdaptersTest {

    @Test
    void adaptsCompletedAppointmentsToCashSnapshots() {
        var useCase = mock(ManageAppointmentsUseCase.class);
        var adapter = new CashAppointmentAdapter(useCase);
        UUID clinic = UUID.randomUUID();
        UUID item = UUID.randomUUID();
        var appointment = Appointment.builder().id(UUID.randomUUID()).patientId(UUID.randomUUID())
                .doctorStaffId(UUID.randomUUID()).quotationId(UUID.randomUUID()).quotationItemId(item)
                .reason("Limpieza").updatedAt(LocalDateTime.now()).build();
        when(useCase.listCompletedByClinic(clinic)).thenReturn(List.of(appointment));

        var result = adapter.listCompletedAppointments(clinic);

        assertEquals(item, result.getFirst().quotationItemIds().getFirst());
        assertEquals("Limpieza", result.getFirst().reason());
        verify(useCase).listCompletedByClinic(clinic);
    }

    @Test
    void validatesOnlyActiveDebitBankAccountsAndRejectsMissingIds() {
        var useCase = mock(ManageOpeningBalancesUseCase.class);
        var adapter = new CashBankAccountValidatorAdapter(useCase);
        UUID clinic = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        when(useCase.listBankAccounts(clinic)).thenReturn(List.of(
                BankAccount.builder().id(targetId).bankName("Banco Principal").alias("Operativa")
                        .accountLast4("1234").accountType(BankAccountType.DEBIT)
                        .accountKind(OperationalAccountKind.BANK).active(true).build(),
                BankAccount.builder().id(UUID.randomUUID()).accountType(BankAccountType.CREDIT).active(true).build(),
                BankAccount.builder().id(UUID.randomUUID()).accountType(BankAccountType.DEBIT).active(false).build()));

        var result = adapter.findActiveDebitAccount(targetId, clinic).orElseThrow();

        assertEquals("Operativa ****1234", result.displayName());
        assertTrue(adapter.findActiveDebitAccount(null, clinic).isEmpty());
        assertTrue(adapter.findActiveDebitAccount(targetId, null).isEmpty());
        assertTrue(adapter.findActiveDebitAccount(UUID.randomUUID(), clinic).isEmpty());
    }

    @Test
    void validatesPatientOwnershipAndMissingPatients() {
        var useCase = mock(GetPatientUseCase.class);
        var adapter = new CashPatientValidatorAdapter(useCase);
        UUID patientId = UUID.randomUUID();
        UUID clinic = UUID.randomUUID();
        when(useCase.getPatientById(patientId)).thenReturn(Optional.of(Patient.builder()
                .id(patientId).clinicId(clinic).firstName("Ana").build()));

        assertTrue(adapter.existsByIdAndClinicId(patientId, clinic));
        assertFalse(adapter.existsByIdAndClinicId(patientId, UUID.randomUUID()));
        when(useCase.getPatientById(patientId)).thenReturn(Optional.empty());
        assertFalse(adapter.existsByIdAndClinicId(patientId, clinic));
    }

    @Test
    void mapsQuotationItemsAndAcceptedStatus() {
        var useCase = mock(QuotationLookupUseCase.class);
        var adapter = new CashQuotationValidatorAdapter(useCase);
        UUID quotationId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        UUID clinic = UUID.randomUUID();
        var quotation = Quotation.builder().id(quotationId).patientId(patientId).clinicId(clinic)
                .status(QuotationStatus.ACCEPTED).items(List.of(QuotationItem.builder()
                        .id(UUID.randomUUID()).description("Consulta").laborCharge(new BigDecimal("500")).build())).build();
        when(useCase.findQuotationForSystem(quotationId, patientId, clinic)).thenReturn(Optional.of(quotation));

        var result = adapter.findQuotation(quotationId, patientId, clinic).orElseThrow();

        assertTrue(result.accepted());
        assertEquals(new BigDecimal("500.00"), result.grandTotal());
        assertEquals("Consulta", result.items().getFirst().description());
        when(useCase.findQuotationForSystem(quotationId, patientId, clinic)).thenReturn(Optional.empty());
        assertTrue(adapter.findQuotation(quotationId, patientId, clinic).isEmpty());
    }

    @Test
    void mapsActiveStaffSnapshotAndEmptyLookup() {
        var useCase = mock(ManageClinicStaffUseCase.class);
        var adapter = new CashStaffValidatorAdapter(useCase);
        UUID staffId = UUID.randomUUID();
        UUID clinic = UUID.randomUUID();
        when(useCase.getActiveStaffById(staffId, clinic)).thenReturn(Optional.of(
                new ManageClinicStaffUseCase.StaffSummary(staffId, clinic, UUID.randomUUID(), null, "Ana Pérez")));

        var result = adapter.findActiveStaff(staffId, clinic).orElseThrow();

        assertEquals(staffId, result.staffId());
        assertEquals("Ana Pérez", result.fullName());
        when(useCase.getActiveStaffById(staffId, clinic)).thenReturn(Optional.empty());
        assertTrue(adapter.findActiveStaff(staffId, clinic).isEmpty());
    }
}
