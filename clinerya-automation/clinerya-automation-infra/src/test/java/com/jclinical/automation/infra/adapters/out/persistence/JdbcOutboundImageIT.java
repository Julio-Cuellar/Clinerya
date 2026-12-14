package com.jclinical.automation.infra.adapters.out.persistence;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.automation.domain.model.OutboundReply;
import com.jclinical.automation.domain.model.PatientNotification;
import com.jclinical.automation.domain.model.QueuedMessage;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * La imagen del QR de cobro viaja por la cola de WhatsApp contra PostgreSQL real. Opcional: solo corre con
 * {@code AUTOMATION_IT_JDBC_URL} (y {@code _USER}/{@code _PASSWORD}) sobre una base con las migraciones aplicadas;
 * trabaja solo con las filas de un teléfono propio. Correr con {@code -Dtest=JdbcOutboundImageIT}.
 */
@EnabledIfEnvironmentVariable(named = "AUTOMATION_IT_JDBC_URL", matches = ".+")
class JdbcOutboundImageIT {

    private static final UUID CLINIC = UUID.fromString("c1c1c1c1-0000-0000-0000-00000000a4b1");
    private static final String PHONE = "5215500004001";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 4, 2};

    private static final LocalDateTime NOW = LocalDateTime.of(2030, 1, 1, 12, 0);

    private JdbcTemplate jdbc;
    private JdbcOutboundMessageQueue queue;
    private JdbcOutboundDispatchRepository dispatch;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("AUTOMATION_IT_JDBC_URL"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_PASSWORD", "")));
        jdbc.update("DELETE FROM automation.outbound_messages WHERE clinic_id = ?", CLINIC);
        ObjectMapper mapper = new ObjectMapper();
        ConversationOptionsCodec codec = new ConversationOptionsCodec(mapper);
        queue = new JdbcOutboundMessageQueue(jdbc, codec, mapper, Clock.fixed(NOW.toInstant(ZoneOffset.UTC), ZoneOffset.UTC));
        dispatch = new JdbcOutboundDispatchRepository(jdbc, codec, mapper);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM automation.outbound_messages WHERE clinic_id = ?", CLINIC);
    }

    private QueuedMessage next() {
        return dispatch.lockNextDue(NOW.plusMinutes(1)).orElseThrow();
    }

    @Test
    void anImageMessageComesBackWithItsImageCaptionAndFallbackText() {
        queue.enqueue(new PatientNotification(CLINIC, PHONE, OutboundReply.image("texto de respaldo", PNG, "Escanea"), null,
                null, List.of("texto de respaldo")));

        OutboundReply reply = next().reply();

        assertTrue(reply.hasImage());
        assertArrayEquals(PNG, reply.imagePng());
        assertEquals("Escanea", reply.imageCaption());
        assertEquals("texto de respaldo", reply.text());
    }

    @Test
    void aPlainMessageHasNoImage() {
        queue.enqueue(new PatientNotification(CLINIC, PHONE, OutboundReply.text("hola")));

        assertFalse(next().reply().hasImage());
    }

    @Test
    void theImageIsErasedOnceTheMessageIsSent() {
        queue.enqueue(new PatientNotification(CLINIC, PHONE, OutboundReply.image("t", PNG, "c"), null, null, List.of("t")));
        QueuedMessage message = next();

        dispatch.markSent(message.id(), "wamid.X", false, NOW);

        assertNull(jdbc.queryForObject("SELECT image_png FROM automation.outbound_messages WHERE id = ?", byte[].class,
                message.id()));
    }

    @Test
    void theImageIsErasedWhenTheMessageFailsForGood() {
        queue.enqueue(new PatientNotification(CLINIC, PHONE, OutboundReply.image("t", PNG, "c"), null, null, List.of("t")));
        QueuedMessage message = next();

        dispatch.markFailed(message.id(), 5, "HTTP 400", NOW);

        assertNull(jdbc.queryForObject("SELECT image_png FROM automation.outbound_messages WHERE id = ?", byte[].class,
                message.id()));
    }

    @Test
    void theImageSurvivesARetryBecauseTheMessageIsStillPending() {
        queue.enqueue(new PatientNotification(CLINIC, PHONE, OutboundReply.image("t", PNG, "c"), null, null, List.of("t")));
        QueuedMessage message = next();

        dispatch.scheduleRetry(message.id(), 1, NOW.plusMinutes(1), "HTTP 503");

        assertArrayEquals(PNG, jdbc.queryForObject("SELECT image_png FROM automation.outbound_messages WHERE id = ?",
                byte[].class, message.id()));
    }

    @Test
    void persistsAndReadsThePaymentMessageKind() {
        UUID intent = UUID.randomUUID();
        queue.enqueue(new PatientNotification(CLINIC, PHONE, OutboundReply.text("progreso"), null, null, List.of("progreso"),
                intent, 2, null, true, "PROGRESS"));

        assertEquals("PROGRESS", next().paymentMessageKind());
    }
}
