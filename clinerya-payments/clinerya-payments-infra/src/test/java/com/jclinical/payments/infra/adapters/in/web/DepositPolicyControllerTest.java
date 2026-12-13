package com.jclinical.payments.infra.adapters.in.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.policy.DepositMode;
import com.jclinical.payments.domain.settings.DepositPolicyView;
import com.jclinical.payments.domain.settings.ManageDepositPolicyUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class DepositPolicyControllerTest {
    private final UUID clinic = UUID.randomUUID(), user = UUID.randomUUID();
    private final ManageDepositPolicyUseCase policies = mock(ManageDepositPolicyUseCase.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new DepositPolicyController(policies, p -> user)).build();

    @Test void getReturnsPolicyAndLimitsForTheClinicInTheRoute() throws Exception {
        when(policies.getDepositPolicy(user, clinic)).thenReturn(new DepositPolicyView(false, DepositMode.FIXED,
                null, null, 900, 500000, 360, 1800));
        mvc.perform(get("/api/v1/clinics/{clinicId}/payments/settings/deposit-policy", clinic))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.mode").value("FIXED")).andExpect(jsonPath("$.qrTtlSeconds").value(900))
                .andExpect(jsonPath("$.maxFixedAmountCents").value(500000));
        verify(policies).getDepositPolicy(user, clinic);
    }
    @Test void putUsesRouteClinicAndPassesIntegerUnits() throws Exception {
        when(policies.saveDepositPolicy(eq(user), eq(clinic), any())).thenReturn(new DepositPolicyView(true,
                DepositMode.PERCENT, null, 1250, 900, 500000, 360, 1800));
        mvc.perform(put("/api/v1/clinics/{clinicId}/payments/settings/deposit-policy", clinic)
                .contentType("application/json").content("""
                        {"enabled":true,"mode":"PERCENT","fixedAmountCents":null,"percentBasisPoints":1250,"qrTtlSeconds":900}
                        """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.percentBasisPoints").value(1250));
        verify(policies).saveDepositPolicy(eq(user), eq(clinic), eq(
                new ManageDepositPolicyUseCase.DepositPolicyCommand(true, DepositMode.PERCENT, null, 1250, 900)));
    }
}
