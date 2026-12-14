package com.jclinical.automation.infra.adapters.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.automation.domain.model.OutboundReply;
import com.jclinical.automation.domain.model.DoctorNotice;
import com.jclinical.automation.domain.model.PatientNotification;
import com.jclinical.automation.domain.model.PaymentProgressPhase;
import com.jclinical.automation.domain.model.QueuedMessage;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** ITs para fase por intento y supresión durable del progreso antes del despacho. */
@EnabledIfEnvironmentVariable(named = "AUTOMATION_IT_JDBC_URL", matches = ".+")
class JdbcPaymentProgressIT {

    private static final UUID CLINIC = UUID.fromString("c1c1c1c1-0000-0000-0000-00000000a4d2");
    private static final UUID REQUEST = UUID.fromString("c1c1c1c1-0000-0000-0000-00000000a4d3");
    private static final UUID INTENT = UUID.fromString("c1c1c1c1-0000-0000-0000-00000000a4d4");
    private static final String PHONE = "5215500004002";
    private static final Instant NOW = Instant.parse("2030-01-01T12:00:00Z");

    private JdbcTemplate jdbc;
    private JdbcPaymentProgress progress;
    private JdbcOutboundMessageQueue queue;
    private JdbcOutboundDispatchRepository dispatch;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("AUTOMATION_IT_JDBC_URL"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_PASSWORD", "")));
        cleanRows();
        ObjectMapper mapper = new ObjectMapper();
        ConversationOptionsCodec codec = new ConversationOptionsCodec(mapper);
        progress = new JdbcPaymentProgress(jdbc);
        queue = new JdbcOutboundMessageQueue(jdbc, codec, mapper, Clock.fixed(NOW, ZoneOffset.UTC));
        dispatch = new JdbcOutboundDispatchRepository(jdbc, codec, mapper);
    }

    @AfterEach
    void cleanUp() {
        cleanRows();
    }

    private void cleanRows() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM automation.outbound_messages WHERE clinic_id = ?", CLINIC);
        jdbc.update("DELETE FROM automation.payment_progress WHERE intent_id = ?", INTENT);
    }

    @Test
    void progressIsMonotonicPerIntentAndAttemptAndIssuedCancelsPendingQueuedMessage() {
        Instant deadline = NOW.plusSeconds(600);
        assertTrue(progress.advance(INTENT, 1, REQUEST, PaymentProgressPhase.QUEUED, deadline));
        queue.enqueue(new PatientNotification(CLINIC, PHONE, OutboundReply.text("Estamos generando tu QR de anticipo."),
                null, null, List.of(), INTENT, 1, deadline, true));
        QueuedMessage queuedMessage = message();
        assertEquals(INTENT, queuedMessage.paymentIntentId());
        assertEquals(1, queuedMessage.paymentAttempt());
        assertEquals(deadline, queuedMessage.expiresAt());
        assertTrue(queuedMessage.queuedProgress());
        assertTrue(dispatch.isProgressCurrent(queuedMessage, local(NOW.plusSeconds(1))));

        assertTrue(progress.advance(INTENT, 1, REQUEST, PaymentProgressPhase.ISSUED, null));
        assertTrue(progress.isCurrentIssued(INTENT, 1));
        assertFalse(progress.advance(INTENT, 1, REQUEST, PaymentProgressPhase.QUEUED, deadline));
        assertTrue(progress.advance(INTENT, 2, REQUEST, PaymentProgressPhase.QUEUED, deadline));
        assertFalse(progress.isCurrentIssued(INTENT, 2));

        assertEquals("ISSUED", jdbc.queryForObject("SELECT phase FROM automation.payment_progress WHERE intent_id = ? AND attempt_number = 1",
                String.class, INTENT));
        assertEquals("QUEUED", jdbc.queryForObject("SELECT phase FROM automation.payment_progress WHERE intent_id = ? AND attempt_number = 2",
                String.class, INTENT));
        assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM automation.outbound_messages WHERE clinic_id = ?",
                String.class, CLINIC));
        assertFalse(dispatch.isProgressCurrent(queuedMessage, local(NOW.plusSeconds(1))));
        assertTrue(progress.advance(INTENT, 2, REQUEST, PaymentProgressPhase.FAILED, null));
        assertFalse(progress.advance(INTENT, 2, REQUEST, PaymentProgressPhase.SUSPENDED, null));
    }

    @Test
    void expiredProgressCannotPassTheDispatchGuard() {
        Instant deadline = NOW.plusSeconds(30);
        progress.advance(INTENT, 1, REQUEST, PaymentProgressPhase.QUEUED, deadline);
        queue.enqueue(new PatientNotification(CLINIC, PHONE, OutboundReply.text("progreso"), null, null, List.of(),
                INTENT, 1, deadline, true));

        assertFalse(dispatch.isProgressCurrent(message(), local(deadline)));
        assertTrue(progress.isCurrentQueued(INTENT, 1, NOW));
        assertFalse(progress.isCurrentQueued(INTENT, 1, deadline));
    }

    @Test
    void doctorNoticeUsesTheSameOutboundQueueWithoutPaymentProgressMetadata() {
        queue.enqueue(new DoctorNotice(CLINIC, PHONE, "Aviso para el equipo", List.of("Aviso para el equipo")));

        assertEquals("DOCTOR", jdbc.queryForObject("SELECT audience FROM automation.outbound_messages WHERE clinic_id = ?",
                String.class, CLINIC));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM automation.outbound_messages " +
                "WHERE clinic_id = ? AND payment_intent_id IS NOT NULL", Integer.class, CLINIC));
    }

    @Test
    void concurrentQueuedReplayCannotMovePhaseBackAfterIssued() throws Exception {
        progress.advance(INTENT, 1, REQUEST, PaymentProgressPhase.QUEUED, NOW.plusSeconds(600));
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var issued = pool.submit(() -> {
                start.await();
                return new JdbcPaymentProgress(newJdbc()).advance(INTENT, 1, REQUEST, PaymentProgressPhase.ISSUED, null);
            });
            var queued = pool.submit(() -> {
                start.await();
                return new JdbcPaymentProgress(newJdbc()).advance(INTENT, 1, REQUEST, PaymentProgressPhase.QUEUED,
                        NOW.plusSeconds(600));
            });
            start.countDown();
            issued.get();
            queued.get();
        }

        assertEquals("ISSUED", jdbc.queryForObject("SELECT phase FROM automation.payment_progress WHERE intent_id = ? AND attempt_number = 1",
                String.class, INTENT));
    }

    private JdbcTemplate newJdbc() {
        return new JdbcTemplate(new DriverManagerDataSource(System.getenv("AUTOMATION_IT_JDBC_URL"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_PASSWORD", "")));
    }

    private QueuedMessage message() {
        return dispatch.lockNextDue(LocalDateTime.ofInstant(NOW.plusSeconds(1), ZoneOffset.UTC)).orElseThrow();
    }

    private LocalDateTime local(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
    }
}
