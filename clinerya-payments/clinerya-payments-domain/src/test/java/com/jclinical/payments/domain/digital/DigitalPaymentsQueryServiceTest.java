package com.jclinical.payments.domain.digital;

import com.jclinical.core.payments.PaymentMessageLog;
import com.jclinical.core.payments.PaymentMessageLogPort;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DigitalPaymentsQueryServiceTest {
    private static final UUID CLINIC = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID INTENT = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");
    private final MemoryReader reader = new MemoryReader();
    private final DigitalPaymentsPermissionPort permission = new DigitalPaymentsPermissionPort() {
        @Override public boolean canView(UUID userId, UUID clinicId) { return true; }
        @Override public boolean canManage(UUID userId, UUID clinicId) { return false; }
    };

    @Test
    void deniesWithoutViewPermissionAndHidesOtherClinicIntent() {
        var denied = new DigitalPaymentsQueryService(reader, PaymentMessageLogPort.NONE,
                new DigitalPaymentsPermissionPort() {
                    @Override public boolean canView(UUID userId, UUID clinicId) { return false; }
                    @Override public boolean canManage(UUID userId, UUID clinicId) { return false; }
                });
        assertThrows(ClinicAccessDeniedException.class, () -> denied.summary(USER, CLINIC));
        reader.data = Optional.empty();
        assertThrows(DigitalPaymentNotFoundException.class, () -> service().detail(USER, CLINIC, INTENT));
    }

    @Test
    void mergesTimelineAndMessagesChronologicallyAndMarksNoneUnavailable() {
        reader.data = Optional.of(new DigitalPaymentDetailData(row("UNKNOWN", null, "PEY_RATE_LIMITED"), null, List.of(
                new TimelineEntry(NOW.plusSeconds(10), "STATUS", "UNKNOWN", "WARN", "Estado", "Pendiente"))));
        var withMessages = service((clinic, intent) -> List.of(new PaymentMessageLog(UUID.randomUUID(), "NOTICE", "FAILED",
                "CHANNEL_ERROR", false, 1, NOW, null)));
        var result = withMessages.detail(USER, CLINIC, INTENT);
        assertTrue(result.messagesAvailable());
        assertEquals(List.of("MESSAGE", "STATUS"), result.timeline().stream().map(TimelineEntry::source).toList());
        assertEquals("Pey limitó las solicitudes (HTTP 429)", result.errorSummary());
        assertEquals("NO_PERMISSION", result.allowedActions().getFirst().reason());
        assertTrue(result.allowedActions().stream().skip(1).allMatch(a -> !a.enabled() && "NOT_AVAILABLE_YET".equals(a.reason())));
        assertFalse(service(PaymentMessageLogPort.NONE).detail(USER, CLINIC, INTENT).messagesAvailable());
    }

    @Test
    void usesFailureReasonBeforeEvidenceAndBuildsThirtyDayDefault() {
        var service = service();
        var page = service.list(USER, CLINIC, new DigitalPaymentsFilter(Set.of(), null, null, null, null, null, null, false, 0, 20));
        assertEquals(NOW.minusSeconds(30L * 24 * 3600), reader.lastFilter.from());
        assertEquals(NOW, reader.lastFilter.to());
        reader.data = Optional.of(new DigitalPaymentDetailData(row("ISSUE_FAILED", "ACCEPTANCE_DEADLINE_EXPIRED", "PEY_RATE_LIMITED"), null, List.of()));
        assertEquals("La solicitud ya no podía aceptarse a tiempo", service.detail(USER, CLINIC, INTENT).errorSummary());
        assertEquals(0, page.total());
    }

    private DigitalPaymentsQueryService service() { return service(PaymentMessageLogPort.NONE); }
    private DigitalPaymentsQueryService service(PaymentMessageLogPort messages) {
        return new DigitalPaymentsQueryService(reader, messages, permission, java.time.Clock.fixed(NOW, java.time.ZoneOffset.UTC));
    }
    private static DigitalPaymentRow row(String status, String reason, String cause) {
        return new DigitalPaymentRow(INTENT, UUID.randomUUID(), UUID.randomUUID(), PaymentIntentStatus.valueOf(status), 1,
                5000, "CODI", reason, cause, "PEY_RATE_LIMITED".equals(cause) ? 429 : null, "DONE", NOW, NOW, null);
    }
    private static final class MemoryReader implements DigitalPaymentsReadPort {
        Optional<DigitalPaymentDetailData> data = Optional.of(new DigitalPaymentDetailData(row("UNKNOWN", null, "PEY_RATE_LIMITED"), null, List.of()));
        DigitalPaymentsFilter lastFilter;
        @Override public DigitalPaymentsPage list(UUID clinicId, DigitalPaymentsFilter filter) {
            lastFilter = filter;
            return new DigitalPaymentsPage(List.of(), 0, filter.page(), filter.size());
        }
        @Override public DigitalPaymentsSummary summary(UUID clinicId) { return new DigitalPaymentsSummary(Map.of(), 0, 0, java.time.Duration.ZERO, 0); }
        @Override public Optional<DigitalPaymentDetailData> detail(UUID clinicId, UUID intentId) { return data; }
    }
}
