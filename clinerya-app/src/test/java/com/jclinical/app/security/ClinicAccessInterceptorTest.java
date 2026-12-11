package com.jclinical.app.security;

import com.jclinical.core.security.ClinicMembershipPort;
import com.jclinical.users.infra.adapters.in.web.GlobalExceptionHandler;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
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
    void grantsAccessToActiveClinicStaffThroughMockMvc() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        when(currentUser.getCurrentUserId()).thenReturn(userId);
        when(membership.isActiveStaffMember(userId, clinicId)).thenReturn(true);

        mockMvc().perform(get("/clinics/{clinicId}/agenda", clinicId))
                .andExpect(status().isOk())
                .andExpect(content().string("agenda"));

        verify(membership).isActiveStaffMember(userId, clinicId);
    }

    @Test
    void deniesNonStaffWith403AndApiMessageThroughMockMvc() throws Exception {
        UUID clinicId = UUID.randomUUID();
        when(currentUser.getCurrentUserId()).thenReturn(UUID.randomUUID());
        when(membership.isActiveStaffMember(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(clinicId))).thenReturn(false);

        mockMvc().perform(get("/clinics/{clinicId}/agenda", clinicId))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("No perteneces al personal de esta clínica."));
    }

    @Test
    void rejectsInvalidClinicIds() {
        MockHttpServletRequest invalidRequest = new MockHttpServletRequest();
        invalidRequest.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("clinicId", "not-a-uuid"));
        assertThrows(IllegalArgumentException.class, () -> interceptor.preHandle(invalidRequest, new MockHttpServletResponse(), new Object()));
    }

    private MockMvc mockMvc() {
        return MockMvcBuilders.standaloneSetup(new ClinicAgendaController())
                .addInterceptors(interceptor)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @RestController
    static class ClinicAgendaController {

        @GetMapping("/clinics/{clinicId}/agenda")
        String agenda() {
            return "agenda";
        }
    }

    private static MockHttpServletRequest requestFor(UUID clinicId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("clinicId", clinicId.toString()));
        return request;
    }
}
