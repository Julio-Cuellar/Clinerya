package com.jclinical.payments.domain.digital;

import com.jclinical.core.payments.PaymentMessageLog;
import com.jclinical.core.payments.PaymentMessageLogPort;
import com.jclinical.core.security.ClinicAccessDeniedException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Consultas autorizadas a pagos digitales. Instantes del filtro y timeline son UTC; montos permanecen en centavos. */
public final class DigitalPaymentsQueryService {
    private static final List<String> ACTIONS = List.of("RESEND_QR", "REISSUE_QR", "REISSUE_AFTER_UNKNOWN",
            "CASE_RESOLVE", "CASE_DISPOSITION", "CASE_CLOSE_UNPAID");
    private final DigitalPaymentsReadPort payments;
    private final PaymentMessageLogPort messages;
    private final DigitalPaymentsPermissionPort permissions;
    private final Clock clock;
    private final PaymentStaffActionStore actions;
    private final DigitalPaymentActionPolicy resendPolicy;

    public DigitalPaymentsQueryService(DigitalPaymentsReadPort payments, PaymentMessageLogPort messages,
                                       DigitalPaymentsPermissionPort permissions) {
        this(payments, messages, permissions, Clock.systemUTC());
    }

    public DigitalPaymentsQueryService(DigitalPaymentsReadPort payments, PaymentMessageLogPort messages,
                                       DigitalPaymentsPermissionPort permissions, Clock clock) {
        this(payments, messages, permissions, clock, null, 3, 2);
    }

    public DigitalPaymentsQueryService(DigitalPaymentsReadPort payments, PaymentMessageLogPort messages,
                                       DigitalPaymentsPermissionPort permissions, Clock clock,
                                       PaymentStaffActionStore actions, int maxResendsPerHour, long minimumIntervalMinutes) {
        this.payments = payments;
        this.messages = messages;
        this.permissions = permissions;
        this.clock = clock;
        this.actions = actions;
        this.resendPolicy = new DigitalPaymentActionPolicy(maxResendsPerHour, minimumIntervalMinutes);
    }

    public DigitalPaymentsPage list(UUID userId, UUID clinicId, DigitalPaymentsFilter filter) {
        requireView(userId, clinicId);
        var now = clock.instant();
        var normalized = new DigitalPaymentsFilter(filter.statuses(),
                filter.from() == null ? now.minus(Duration.ofDays(30)) : filter.from(),
                filter.to() == null ? now : filter.to(), filter.minAmountCents(), filter.maxAmountCents(),
                filter.patientId(), filter.requestId(), filter.onlyErrors(), filter.page(), filter.size());
        return payments.list(clinicId, normalized);
    }

    public DigitalPaymentsSummary summary(UUID userId, UUID clinicId) {
        requireView(userId, clinicId);
        return payments.summary(clinicId);
    }

    public DigitalPaymentDetail detail(UUID userId, UUID clinicId, UUID intentId) {
        requireView(userId, clinicId);
        DigitalPaymentDetailData data = payments.detail(clinicId, intentId).orElseThrow(DigitalPaymentNotFoundException::new);
        List<TimelineEntry> timeline = new ArrayList<>(data.timeline());
        boolean available = messages != PaymentMessageLogPort.NONE;
        if (available) {
            List<PaymentMessageLog> logs = messages.findByIntent(clinicId, intentId);
            if (logs != null) logs.stream().map(DigitalPaymentsQueryService::asTimeline).forEach(timeline::add);
        }
        timeline.sort(Comparator.comparing(TimelineEntry::at, Comparator.nullsFirst(Comparator.naturalOrder())));
        DigitalPaymentRow row = data.row();
        String error = row.failureReason() == null
                ? PaymentFailureCauses.describe(row.lastCauseCode(), row.lastHttpStatus())
                : PaymentFailureCauses.describe(row.failureReason(), null);
        boolean canManage = permissions.canManage(userId, clinicId);
        int count = actions == null ? 0 : actions.countByIntentSince(clinicId, intentId, PaymentStaffAction.Kind.RESEND_QR,
                clock.instant().minus(Duration.ofHours(1)));
        Instant last = actions == null ? null : actions.lastRequestedAt(clinicId, intentId, PaymentStaffAction.Kind.RESEND_QR).orElse(null);
        boolean paidOrNotIssued = row.status() != com.jclinical.payments.domain.intent.PaymentIntentStatus.ISSUED;
        var resendFacts = new ResendFactsPort.ResendFacts(row.intentId(), clinicId, row.requestId(), row.status().name(), row.amountCents(), row.expiresAt(), paidOrNotIssued);
        String resendReason = resendPolicy.reason(resendFacts, clock.instant(), count, last, canManage, null, row.amountCents());
        return new DigitalPaymentDetail(row, data.maskedChargeRef(), error, available, timeline,
                ACTIONS.stream().map(kind -> "RESEND_QR".equals(kind)
                        ? new AllowedAction(kind, resendReason == null, resendReason)
                        : new AllowedAction(kind, false, "NOT_AVAILABLE_YET")).toList());
    }

    private void requireView(UUID userId, UUID clinicId) {
        if (userId == null || clinicId == null || !permissions.canView(userId, clinicId)) {
            throw new ClinicAccessDeniedException(userId == null ? "Usuario no autenticado." :
                    "No tienes permiso para consultar los pagos digitales de esta clínica.");
        }
    }

    private static TimelineEntry asTimeline(PaymentMessageLog message) {
        String status = safeCode(message.status(), "UNKNOWN");
        String kind = safeCode(message.kind(), "UNKNOWN");
        String title = switch (status) {
            case "SENT" -> "Mensaje enviado al paciente";
            case "FAILED" -> "No se pudo enviar el mensaje al paciente";
            case "PENDING", "SENDING" -> "Mensaje pendiente de envío";
            case "CANCELLED" -> "Mensaje cancelado";
            default -> "Estado del mensaje registrado";
        };
        String detail = "Tipo " + kind + "; estado " + status;
        if (message.failureCode() != null && !message.failureCode().isBlank()) detail += "; causa " + safeCode(message.failureCode(), "CHANNEL_ERROR");
        if (message.viaTemplate()) detail += "; enviado con plantilla";
        return new TimelineEntry(message.sentAt() == null ? message.createdAt() : message.sentAt(), "MESSAGE",
                "MESSAGE_" + status, "FAILED".equals(status) ? "WARN" : "INFO", title, detail);
    }

    private static String safeCode(String value, String fallback) {
        return value != null && value.matches("[A-Z0-9_]{1,40}") ? value : fallback;
    }
}
