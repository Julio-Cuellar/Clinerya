package com.jclinical.staff.infra.adapters.in.web;

import com.jclinical.staff.domain.model.StaffPayFrequency;
import com.jclinical.staff.domain.model.StaffPaymentMethod;
import com.jclinical.staff.domain.ports.in.ManageStaffCompensationUseCase;
import com.jclinical.staff.domain.ports.out.UserDirectoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.security.Principal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StaffCompensationControllerTest {

    @Mock ManageStaffCompensationUseCase compensationUseCase;
    @Mock UserDirectoryPort userDirectory;
    @Mock Principal principal;

    private StaffCompensationController controller;
    private UUID clinicId;
    private UUID staffId;
    private UUID userId;

    @BeforeEach
    void setUp() {
        controller = new StaffCompensationController(compensationUseCase, userDirectory);
        clinicId = UUID.randomUUID();
        staffId = UUID.randomUUID();
        userId = UUID.randomUUID();
        when(principal.getName()).thenReturn("admin@example.test");
        when(userDirectory.findByEmail("admin@example.test"))
                .thenReturn(Optional.of(new UserDirectoryPort.UserSummary(userId, "Admin", "admin@example.test")));
    }

    @Test
    void readsCompensationAndUpdatesWithParsedEnumsAndIdentity() {
        ManageStaffCompensationUseCase.CompensationSummary summary = new ManageStaffCompensationUseCase.CompensationSummary(
                staffId, clinicId, new BigDecimal("25000.00"), StaffPayFrequency.MONTHLY, StaffPaymentMethod.BANK_TRANSFER,
                "012345678901234567", "RFC", "CURP", "NSS");
        when(compensationUseCase.listByClinic(clinicId)).thenReturn(List.of(summary));
        when(compensationUseCase.getCompensation(clinicId, staffId)).thenReturn(summary);
        when(compensationUseCase.updateCompensation(org.mockito.ArgumentMatchers.eq(clinicId),
                org.mockito.ArgumentMatchers.eq(userId), org.mockito.ArgumentMatchers.eq(staffId),
                org.mockito.ArgumentMatchers.any(ManageStaffCompensationUseCase.CompensationInput.class))).thenReturn(summary);

        assertEquals(1, controller.listCompensation(clinicId).getBody().size());
        assertEquals(summary, controller.getCompensation(clinicId, staffId).getBody());
        assertEquals(summary, controller.updateCompensation(clinicId, staffId,
                new StaffCompensationController.CompensationRequest(new BigDecimal("25000"), " monthly ",
                        "bank_transfer", "012345678901234567", "RFC", "CURP", "NSS"), principal).getBody());
        ArgumentCaptor<ManageStaffCompensationUseCase.CompensationInput> input =
                ArgumentCaptor.forClass(ManageStaffCompensationUseCase.CompensationInput.class);
        verify(compensationUseCase).updateCompensation(org.mockito.ArgumentMatchers.eq(clinicId),
                org.mockito.ArgumentMatchers.eq(userId), org.mockito.ArgumentMatchers.eq(staffId), input.capture());
        assertEquals(StaffPayFrequency.MONTHLY, input.getValue().payFrequency());
        assertEquals(StaffPaymentMethod.BANK_TRANSFER, input.getValue().paymentMethod());
        assertEquals("012345678901234567", input.getValue().paymentAccountClabe());
    }

    @Test
    void permitsOmittedEnumValuesAndRejectsInvalidIdentityAndEnums() {
        when(compensationUseCase.updateCompensation(org.mockito.ArgumentMatchers.eq(clinicId),
                org.mockito.ArgumentMatchers.eq(userId), org.mockito.ArgumentMatchers.eq(staffId),
                org.mockito.ArgumentMatchers.any(ManageStaffCompensationUseCase.CompensationInput.class)))
                .thenReturn(new ManageStaffCompensationUseCase.CompensationSummary(staffId, clinicId, null, null, null,
                        null, null, null, null));
        controller.updateCompensation(clinicId, staffId,
                new StaffCompensationController.CompensationRequest(null, " ", null, null, null, null, null), principal);
        ArgumentCaptor<ManageStaffCompensationUseCase.CompensationInput> input =
                ArgumentCaptor.forClass(ManageStaffCompensationUseCase.CompensationInput.class);
        verify(compensationUseCase).updateCompensation(org.mockito.ArgumentMatchers.eq(clinicId),
                org.mockito.ArgumentMatchers.eq(userId), org.mockito.ArgumentMatchers.eq(staffId), input.capture());
        assertNull(input.getValue().payFrequency());
        assertNull(input.getValue().paymentMethod());
        assertThrows(IllegalArgumentException.class, () -> controller.updateCompensation(clinicId, staffId,
                new StaffCompensationController.CompensationRequest(null, "YEARLY", null, null, null, null, null), principal));
        assertThrows(IllegalArgumentException.class, () -> controller.updateCompensation(clinicId, staffId,
                new StaffCompensationController.CompensationRequest(null, null, "CHECK", null, null, null, null), principal));
        assertThrows(IllegalStateException.class, () -> controller.updateCompensation(clinicId, staffId,
                new StaffCompensationController.CompensationRequest(null, null, null, null, null, null, null), null));
        when(userDirectory.findByEmail("admin@example.test")).thenReturn(Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> controller.updateCompensation(clinicId, staffId,
                new StaffCompensationController.CompensationRequest(null, null, null, null, null, null, null), principal));
    }
}
