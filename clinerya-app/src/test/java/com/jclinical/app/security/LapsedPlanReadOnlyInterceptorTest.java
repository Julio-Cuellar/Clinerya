package com.jclinical.app.security;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.ClinicPlanEntitlementPort;
import com.jclinical.core.plan.PlanReadOnlyException;
import com.jclinical.core.plan.PlanSnapshot;
import com.jclinical.core.plan.PlanStatus;
import com.jclinical.patients.domain.model.Patient;
import com.jclinical.patients.domain.ports.in.GetPatientUseCase;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

class LapsedPlanReadOnlyInterceptorTest {

    private final UUID clinicId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final ClinicPlanEntitlementPort plans = mock(ClinicPlanEntitlementPort.class);
    private final GetPatientUseCase patients = mock(GetPatientUseCase.class);
    private final LapsedPlanReadOnlyInterceptor interceptor = new LapsedPlanReadOnlyInterceptor(plans, patients);

    private void planIs(PlanStatus status) {
        when(plans.findPlanOrEmpty(clinicId)).thenReturn(Optional.of(new PlanSnapshot(ClinicPlanCode.MAX, status, 0, 0L)));
    }

    private MockHttpServletRequest clinicRequest(String method) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, "/api/v1/clinics/" + clinicId + "/anything");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("clinicId", clinicId.toString()));
        return request;
    }

    private MockHttpServletRequest patientRequest(String method, String variable) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, "/api/v1/patients/" + patientId + "/notes");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of(variable, patientId.toString()));
        return request;
    }

    private boolean pass(MockHttpServletRequest request) throws Exception {
        return interceptor.preHandle(request, new MockHttpServletResponse(), new Object());
    }

    private void patientBelongsToTheClinic() {
        Patient patient = mock(Patient.class);
        when(patient.getClinicId()).thenReturn(clinicId);
        when(patients.getPatientById(patientId)).thenReturn(Optional.of(patient));
    }

    @Test
    void aLapsedClinicRejectsEveryWriteMethod() {
        planIs(PlanStatus.LAPSED);
        for (String method : new String[] {"POST", "PUT", "PATCH", "DELETE"}) {
            assertThrows(PlanReadOnlyException.class, () -> pass(clinicRequest(method)), method);
        }
    }

    @Test
    void aLapsedClinicStillAnswersReads() {
        planIs(PlanStatus.LAPSED);
        for (String method : new String[] {"GET", "HEAD", "OPTIONS"}) {
            assertDoesNotThrow(() -> assertTrue(pass(clinicRequest(method))), method);
        }
    }

    @Test
    void activeAndGraceClinicsCanWrite() throws Exception {
        for (PlanStatus status : new PlanStatus[] {PlanStatus.ACTIVE, PlanStatus.GRACE}) {
            planIs(status);
            assertTrue(pass(clinicRequest("POST")), status.name());
        }
    }

    @Test
    void aClinicWithoutPlanIsLeftToThePermissionLayerWhichAlreadyFailsClosed() throws Exception {
        when(plans.findPlanOrEmpty(clinicId)).thenReturn(Optional.empty());

        assertTrue(pass(clinicRequest("POST")));
    }

    @Test
    void patientRoutesResolveTheClinicOfThePatientBeforeJudgingTheWrite() {
        planIs(PlanStatus.LAPSED);
        patientBelongsToTheClinic();

        assertThrows(PlanReadOnlyException.class, () -> pass(patientRequest("POST", "patientId")));
        assertThrows(PlanReadOnlyException.class, () -> pass(patientRequest("PUT", "id")));
        assertDoesNotThrow(() -> assertTrue(pass(patientRequest("GET", "patientId"))));
    }

    @Test
    void anUnknownPatientIsLeftToTheControllerToAnswer404() throws Exception {
        when(patients.getPatientById(patientId)).thenReturn(Optional.empty());

        assertTrue(pass(patientRequest("PUT", "id")));
    }

    @Test
    void routesWithoutAClinicOrPatientAreIgnored() throws Exception {
        assertTrue(pass(new MockHttpServletRequest("POST", "/api/v1/patients")));
    }
}
