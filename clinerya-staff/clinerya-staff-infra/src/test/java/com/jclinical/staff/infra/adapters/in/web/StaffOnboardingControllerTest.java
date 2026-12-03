package com.jclinical.staff.infra.adapters.in.web;

import com.jclinical.staff.domain.model.StaffPayFrequency;
import com.jclinical.staff.domain.model.StaffPaymentMethod;
import com.jclinical.staff.domain.ports.in.ManageStaffCompensationUseCase.CompensationInput;
import com.jclinical.staff.domain.ports.in.ManageStaffOnboardingUseCase;
import com.jclinical.staff.domain.ports.out.UserDirectoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.security.Principal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StaffOnboardingControllerTest {

    @Mock ManageStaffOnboardingUseCase onboardingUseCase;
    @Mock UserDirectoryPort userDirectory;
    @Mock Principal principal;

    private StaffOnboardingController controller;
    private UUID clinicId;
    private UUID invitationId;
    private UUID userId;

    @BeforeEach
    void setUp() {
        controller = new StaffOnboardingController(onboardingUseCase, userDirectory);
        clinicId = UUID.randomUUID();
        invitationId = UUID.randomUUID();
        userId = UUID.randomUUID();
        when(principal.getName()).thenReturn("admin@example.test");
        when(userDirectory.findByEmail("admin@example.test"))
                .thenReturn(Optional.of(new UserDirectoryPort.UserSummary(userId, "Admin", "admin@example.test")));
    }

    @Test
    void attachesInvitationCompensationWithParsedPayrollFields() {
        StaffOnboardingController.CompensationPayload payload = new StaffOnboardingController.CompensationPayload(
                new BigDecimal("18000"), "biweekly", "cash", "CLABE", "RFC", "CURP", "NSS");

        assertEquals(HttpStatus.NO_CONTENT, controller.setInvitationCompensation(clinicId, invitationId, payload, principal).getStatusCode());

        ArgumentCaptor<CompensationInput> input = ArgumentCaptor.forClass(CompensationInput.class);
        verify(onboardingUseCase).setInvitationCompensation(org.mockito.ArgumentMatchers.eq(clinicId),
                org.mockito.ArgumentMatchers.eq(userId), org.mockito.ArgumentMatchers.eq(invitationId), input.capture());
        assertEquals(new BigDecimal("18000"), input.getValue().baseSalary());
        assertEquals(StaffPayFrequency.BIWEEKLY, input.getValue().payFrequency());
        assertEquals(StaffPaymentMethod.CASH, input.getValue().paymentMethod());
        assertEquals("CLABE", input.getValue().paymentAccountClabe());
    }

    @Test
    void acceptsNullPayloadAndOptionalEnumsButRejectsInvalidInputOrIdentity() {
        controller.setInvitationCompensation(clinicId, invitationId, null, principal);
        verify(onboardingUseCase).setInvitationCompensation(clinicId, userId, invitationId, null);
        controller.setInvitationCompensation(clinicId, invitationId,
                new StaffOnboardingController.CompensationPayload(null, " ", null, null, null, null, null), principal);
        ArgumentCaptor<CompensationInput> input = ArgumentCaptor.forClass(CompensationInput.class);
        verify(onboardingUseCase, org.mockito.Mockito.times(2)).setInvitationCompensation(org.mockito.ArgumentMatchers.eq(clinicId),
                org.mockito.ArgumentMatchers.eq(userId), org.mockito.ArgumentMatchers.eq(invitationId), input.capture());
        assertNull(input.getAllValues().get(1).payFrequency());
        assertNull(input.getAllValues().get(1).paymentMethod());
        assertThrows(IllegalArgumentException.class, () -> controller.setInvitationCompensation(clinicId, invitationId,
                new StaffOnboardingController.CompensationPayload(null, "annual", null, null, null, null, null), principal));
        assertThrows(IllegalArgumentException.class, () -> controller.setInvitationCompensation(clinicId, invitationId,
                new StaffOnboardingController.CompensationPayload(null, null, "card", null, null, null, null), principal));
        assertThrows(IllegalStateException.class, () -> controller.setInvitationCompensation(clinicId, invitationId, null, null));
        when(userDirectory.findByEmail("admin@example.test")).thenReturn(Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> controller.setInvitationCompensation(clinicId, invitationId, null, principal));
    }
}
