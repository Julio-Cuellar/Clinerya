package com.jclinical.app.security;

import com.jclinical.core.security.ClinicMembershipPort;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ClinicAccessInterceptorTest {

    private final CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    private final ClinicMembershipPort membership = mock(ClinicMembershipPort.class);
    private final ClinicAccessInterceptor interceptor = new ClinicAccessInterceptor(currentUser, membership);

    @Test
    void ignoresRoutesWithoutClinicPathVariables() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(request, response, new Object()));
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("appointmentId", UUID.randomUUID().toString()));
        assertTrue(interceptor.preHandle(request, response, new Object()));
        verify(currentUser, never()).getCurrentUserId();
    }

    @Test
    void grantsAccessToActiveClinicStaff() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        when(currentUser.getCurrentUserId()).thenReturn(userId);
        when(membership.isActiveStaffMember(userId, clinicId)).thenReturn(true);
        MockHttpServletRequest request = requestFor(clinicId);
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(request, response, new Object()));
        verify(membership).isActiveStaffMember(userId, clinicId);
    }

    @Test
    void forbidsNonStaffAndRejectsInvalidClinicIds() throws Exception {
        UUID clinicId = UUID.randomUUID();
        when(currentUser.getCurrentUserId()).thenReturn(UUID.randomUUID());
        when(membership.isActiveStaffMember(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(clinicId))).thenReturn(false);
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(requestFor(clinicId), response, new Object()));
        org.junit.jupiter.api.Assertions.assertEquals(403, response.getStatus());
        assertTrue(response.getErrorMessage().contains("No perteneces"));

        MockHttpServletRequest invalidRequest = new MockHttpServletRequest();
        invalidRequest.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("clinicId", "not-a-uuid"));
        assertThrows(IllegalArgumentException.class, () -> interceptor.preHandle(invalidRequest, new MockHttpServletResponse(), new Object()));
    }

    private static MockHttpServletRequest requestFor(UUID clinicId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("clinicId", clinicId.toString()));
        return request;
    }
}
