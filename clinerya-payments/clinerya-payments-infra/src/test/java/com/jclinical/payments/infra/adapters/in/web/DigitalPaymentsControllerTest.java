package com.jclinical.payments.infra.adapters.in.web;

import com.jclinical.core.payments.PaymentMessageLogPort;
import com.jclinical.payments.domain.digital.*;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DigitalPaymentsControllerTest {
    private static final UUID CLINIC = UUID.fromString("11000000-0000-0000-0000-000000000001");
    private static final UUID INTENT = UUID.fromString("22000000-0000-0000-0000-000000000002");
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        MemoryReader reader = new MemoryReader();
        DigitalPaymentsPermissionPort permissions = new DigitalPaymentsPermissionPort() {
            @Override public boolean canView(UUID user, UUID clinic) { return user != null && CLINIC.equals(clinic); }
            @Override public boolean canManage(UUID user, UUID clinic) { return false; }
        };
        var service = new DigitalPaymentsQueryService(reader, PaymentMessageLogPort.NONE, permissions);
        mvc = MockMvcBuilders.standaloneSetup(new DigitalPaymentsController(service, principal -> UUID.randomUUID())).build();
    }

    @Test
    void rejectsUnknownStatusAndInvalidPaginationAndRangeAsBadRequest() throws Exception {
        mvc.perform(get(path()).param("status", "ISSUED,NOT_A_STATUS"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(path()).param("size", "101"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(path()).param("from", "2026-12-13T12:00:00Z").param("to", "2026-12-13T12:00:00Z"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(path()).param("minAmountCents", "500").param("maxAmountCents", "200"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void servesListSummaryAndDetailJsonShapes() throws Exception {
        mvc.perform(get(path()).param("status", "UNKNOWN,ISSUED").param("page", "1").param("size", "5"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rows").isArray())
                .andExpect(jsonPath("$.page").value(1)).andExpect(jsonPath("$.size").value(5));
        mvc.perform(get(path() + "/summary"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.readyJobs").value(0))
                .andExpect(jsonPath("$.oldestReadyAgeSeconds").value(0));
        mvc.perform(get(path() + "/" + INTENT))
                .andExpect(status().isOk()).andExpect(jsonPath("$.row.intentId").value(INTENT.toString()))
                .andExpect(jsonPath("$.messagesAvailable").value(false))
                .andExpect(jsonPath("$.allowedActions[0].enabled").value(false));
    }

    @Test
    void mapsMissingIntentToNotFound() throws Exception {
        mvc.perform(get(path() + "/" + UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/clinics/33000000-0000-0000-0000-000000000003/payments/digital/summary"))
                .andExpect(status().isForbidden());
    }

    private static String path() { return "/api/v1/clinics/" + CLINIC + "/payments/digital"; }

    private static final class MemoryReader implements DigitalPaymentsReadPort {
        private final DigitalPaymentRow row = new DigitalPaymentRow(INTENT, UUID.randomUUID(), UUID.randomUUID(),
                PaymentIntentStatus.UNKNOWN, 1, 12345, "CODI", null, null, null, "NEEDS_REVIEW",
                Instant.parse("2026-12-13T10:00:00Z"), Instant.parse("2026-12-13T11:00:00Z"), null);
        @Override public DigitalPaymentsPage list(UUID clinicId, DigitalPaymentsFilter filter) {
            return new DigitalPaymentsPage(List.of(row), 1, filter.page(), filter.size());
        }
        @Override public DigitalPaymentsSummary summary(UUID clinicId) {
            return new DigitalPaymentsSummary(Map.of(PaymentIntentStatus.UNKNOWN, 1L), 0, 0, java.time.Duration.ZERO, 0);
        }
        @Override public Optional<DigitalPaymentDetailData> detail(UUID clinicId, UUID intentId) {
            return INTENT.equals(intentId) ? Optional.of(new DigitalPaymentDetailData(row, null, List.of())) : Optional.empty();
        }
    }
}
