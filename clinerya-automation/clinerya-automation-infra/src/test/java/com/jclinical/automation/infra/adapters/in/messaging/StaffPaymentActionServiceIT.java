package com.jclinical.automation.infra.adapters.in.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.model.PaymentProgressPhase;
import com.jclinical.automation.domain.ports.out.AppointmentRequestRepositoryPort;
import com.jclinical.automation.domain.ports.out.ConsumedEventsPort;
import com.jclinical.automation.domain.ports.out.PaymentProgressPort;
import com.jclinical.automation.domain.ports.out.SlotBookingPort;
import com.jclinical.automation.domain.service.StaffPaymentActionService;
import com.jclinical.automation.infra.adapters.out.persistence.ConversationOptionsCodec;
import com.jclinical.automation.infra.adapters.out.persistence.JdbcConsumedEvents;
import com.jclinical.automation.infra.adapters.out.persistence.JdbcOutboundMessageQueue;
import com.jclinical.core.events.PaymentQrResendRequestedEvent;
import com.jclinical.core.payments.PaymentQr;
import com.jclinical.core.payments.PaymentQrPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Integración con PostgreSQL: inbox y cola reales producen una sola notificación QR_RESEND ante redelivery. */
@EnabledIfEnvironmentVariable(named = "AUTOMATION_IT_JDBC_URL", matches = ".+")
class StaffPaymentActionServiceIT {

    private static final UUID CLINIC = UUID.fromString("d2d00000-0000-0000-0000-000000000001");
    private static final UUID REQUEST = UUID.fromString("d2d00000-0000-0000-0000-000000000002");
    private static final UUID INTENT = UUID.fromString("d2d00000-0000-0000-0000-000000000003");
    private static final UUID ACTION = UUID.fromString("d2d00000-0000-0000-0000-000000000004");
    private static final UUID EVENT = UUID.fromString("d2d00000-0000-0000-0000-000000000005");
    private static final UUID HOLD = UUID.fromString("d2d00000-0000-0000-0000-000000000006");
    private static final String QR = "0002010102122653codi-test-qr";

    private JdbcTemplate jdbc;
    private Instant now;
    private AppointmentRequest request;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("AUTOMATION_IT_JDBC_URL"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_PASSWORD", "")));
        jdbc.update("DELETE FROM automation.outbound_messages WHERE payment_intent_id = ?", INTENT);
        jdbc.update("DELETE FROM automation.consumed_events WHERE event_id = ?", EVENT);
        now = Instant.parse("2026-12-14T15:00:00Z");
        LocalDateTime start = LocalDateTime.of(2026, 12, 15, 10, 0);
        AppointmentRequest pending = new AppointmentRequest(REQUEST, CLINIC, UUID.randomUUID(), UUID.randomUUID(),
                "Paciente prueba", "5215550000000", UUID.randomUUID(), "Doctora", start, start.plusMinutes(30), HOLD,
                AppointmentRequest.Status.PENDING, List.of(), null, null, LocalDateTime.ofInstant(now, ZoneOffset.UTC), null);
        request = pending.awaitingPayment(HOLD, start, start.plusMinutes(30), 12_550, now.plusSeconds(3600),
                LocalDateTime.ofInstant(now, ZoneOffset.UTC)).paymentEventApplied(INTENT, 1);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM automation.outbound_messages WHERE payment_intent_id = ?", INTENT);
        jdbc.update("DELETE FROM automation.consumed_events WHERE event_id = ?", EVENT);
    }

    @Test
    void aRedeliveredRequestPersistsExactlyOneQrResendMessage() {
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        ConsumedEventsPort inbox = new JdbcConsumedEvents(jdbc);
        JdbcOutboundMessageQueue outbound = new JdbcOutboundMessageQueue(jdbc, new ConversationOptionsCodec(new ObjectMapper()),
                new ObjectMapper(), clock);
        PaymentQrPort qrs = (clinicId, intentId) -> Optional.of(new PaymentQr(intentId, 1, QR,
                now.plusSeconds(1800), 12_550));
        PaymentProgressPort progress = new PaymentProgressPort() {
            @Override public boolean advance(UUID intentId, int attempt, UUID requestId, PaymentProgressPhase phase, Instant deadline) {
                return phase == PaymentProgressPhase.ISSUED;
            }
            @Override public boolean isCurrentQueued(UUID intentId, int attempt, Instant current) { return false; }
            @Override public boolean isCurrentIssued(UUID intentId, int attempt) {
                return INTENT.equals(intentId) && attempt == 1;
            }
        };
        StaffPaymentActionService service = new StaffPaymentActionService(new Requests(), inbox, new Booking(),
                (key, payload) -> { }, outbound, qrs, progress, clock);
        PaymentQrResendRequestedEvent event = new PaymentQrResendRequestedEvent(EVENT, CLINIC, REQUEST, INTENT, ACTION,
                now.plusSeconds(1800), now);

        service.handle(event);
        service.handle(event);

        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM automation.outbound_messages " +
                "WHERE clinic_id = ? AND payment_intent_id = ? AND payment_message_kind = 'QR_RESEND' AND status = 'PENDING'",
                Integer.class, CLINIC, INTENT));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM automation.consumed_events WHERE event_id = ?",
                Integer.class, EVENT));
    }

    private final class Requests implements AppointmentRequestRepositoryPort {
        @Override public AppointmentRequest save(AppointmentRequest value) { return value; }
        @Override public Optional<AppointmentRequest> findByIdAndClinicId(UUID requestId, UUID clinicId) {
            return REQUEST.equals(requestId) && CLINIC.equals(clinicId) ? Optional.of(request) : Optional.empty();
        }
        @Override public List<AppointmentRequest> findPendingByDoctor(UUID clinicId, UUID doctorId) { return List.of(); }
        @Override public List<AppointmentRequest> findOverdue(LocalDateTime cutoff) { return List.of(); }
        @Override public boolean compareAndSet(AppointmentRequest.Status expected, AppointmentRequest next) { return false; }
        @Override public boolean compareAndSetPayment(AppointmentRequest.Status expected, int attempt, UUID intent,
                                                      AppointmentRequest next) { return false; }
        @Override public List<AppointmentRequest> findAwaitingPaymentSweepable(Instant cutoff) { return List.of(); }
        @Override public boolean expireIfSweepable(UUID requestId, UUID clinicId, Instant cutoff) { return false; }
    }

    private static final class Booking implements SlotBookingPort {
        @Override public HoldInfo hold(UUID clinicId, UUID doctor, LocalDateTime start, LocalDateTime end, UUID ref, int minutes) {
            throw new UnsupportedOperationException();
        }
        @Override public HoldInfo renew(UUID clinicId, UUID holdId, Instant expiry) { throw new UnsupportedOperationException(); }
        @Override public void lockSchedule(UUID clinicId, UUID doctor) { }
        @Override public void release(UUID clinicId, UUID holdId) { }
        @Override public UUID book(UUID clinicId, UUID holdId, UUID patientId, String reason) { throw new UnsupportedOperationException(); }
        @Override public Optional<UUID> doctorStaffIdOfUser(UUID clinicId, UUID userId) { return Optional.empty(); }
    }
}
