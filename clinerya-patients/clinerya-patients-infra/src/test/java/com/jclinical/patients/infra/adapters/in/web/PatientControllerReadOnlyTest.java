package com.jclinical.patients.infra.adapters.in.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.ClinicPlanEntitlementPort;
import com.jclinical.core.plan.PlanReadOnlyException;
import com.jclinical.core.plan.PlanSnapshot;
import com.jclinical.core.plan.PlanStatus;
import com.jclinical.core.security.ClinicMembershipPort;
import com.jclinical.patients.domain.model.Patient;
import com.jclinical.patients.domain.ports.in.DeletePatientUseCase;
import com.jclinical.patients.domain.ports.in.GetPatientUseCase;
import com.jclinical.patients.domain.ports.in.RegisterPatientUseCase;
import com.jclinical.patients.domain.ports.in.UpdatePatientUseCase;
import com.jclinical.patients.infra.adapters.in.web.dto.RegisterPatientRequest;
import com.jclinical.users.infra.security.CurrentUserResolver;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PatientControllerReadOnlyTest {

    private final UUID clinicId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final RegisterPatientUseCase register = mock(RegisterPatientUseCase.class);
    private final ClinicPlanEntitlementPort plans = mock(ClinicPlanEntitlementPort.class);
    private final CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    private final ClinicMembershipPort membership = mock(ClinicMembershipPort.class);
    private final PatientController controller = new PatientController(
            register, mock(GetPatientUseCase.class), mock(UpdatePatientUseCase.class), mock(DeletePatientUseCase.class),
            mock(com.jclinical.patients.domain.ports.in.RecordContactConsentUseCase.class), currentUser, membership, plans);

    private RegisterPatientRequest request() {
        return new RegisterPatientRequest(clinicId, "Ana", "Lopez", null, null, null, null, null, null, null, null, null, null, null, null,
                new com.jclinical.patients.infra.adapters.in.web.dto.ContactConsentRequest(false, null));
    }

    private void planIs(PlanStatus status) {
        when(currentUser.getCurrentUserId()).thenReturn(userId);
        when(membership.isActiveStaffMember(userId, clinicId)).thenReturn(true);
        when(plans.findPlanOrEmpty(clinicId)).thenReturn(Optional.of(new PlanSnapshot(ClinicPlanCode.PLUS, status, 0, 0L)));
    }

    @Test
    void registeringAPatientInALapsedClinicIsRefusedBeforeTouchingTheData() {
        planIs(PlanStatus.LAPSED);

        assertThrows(PlanReadOnlyException.class, () -> controller.register(request()));
        verify(register, never()).registerPatient(any());
    }

    @Test
    void registeringAPatientInAnActiveClinicStillWorks() {
        planIs(PlanStatus.ACTIVE);
        Patient registered = mock(Patient.class);
        when(registered.getContactConsent()).thenReturn(com.jclinical.patients.domain.model.ContactConsent.notRecorded());
        when(register.registerPatient(any())).thenReturn(registered);

        assertEquals(201, controller.register(request()).getStatusCode().value());
    }
}
