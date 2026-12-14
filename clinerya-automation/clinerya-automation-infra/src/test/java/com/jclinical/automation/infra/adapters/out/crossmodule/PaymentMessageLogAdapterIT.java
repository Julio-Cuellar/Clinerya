package com.jclinical.automation.infra.adapters.out.crossmodule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.RecordComponent;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@EnabledIfEnvironmentVariable(named = "AUTOMATION_IT_JDBC_URL", matches = ".+")
class PaymentMessageLogAdapterIT {

    private static final UUID CLINIC = UUID.fromString("d0d0d0d0-0000-0000-0000-000000000001");
    private static final UUID OTHER_CLINIC = UUID.fromString("d0d0d0d0-0000-0000-0000-000000000002");
    private static final UUID INTENT = UUID.fromString("d0d0d0d0-0000-0000-0000-000000000003");
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("AUTOMATION_IT_JDBC_URL"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_PASSWORD", "")));
        jdbc.update("DELETE FROM automation.outbound_messages WHERE id IN (?, ?, ?, ?, ?, ?, ?, ?)",
                UUID.fromString("d0d0d0d0-0000-0000-0000-000000000011"),
                UUID.fromString("d0d0d0d0-0000-0000-0000-000000000012"),
                UUID.fromString("d0d0d0d0-0000-0000-0000-000000000021"),
                UUID.fromString("d0d0d0d0-0000-0000-0000-000000000022"),
                UUID.fromString("d0d0d0d0-0000-0000-0000-000000000023"),
                UUID.fromString("d0d0d0d0-0000-0000-0000-000000000024"),
                UUID.fromString("d0d0d0d0-0000-0000-0000-000000000025"),
                UUID.fromString("d0d0d0d0-0000-0000-0000-000000000026"));
    }

    @Test
    void filtersByClinicAndReturnsOnlyNormalizedFailureDataWithAutomationZone() {
        UUID first = UUID.fromString("d0d0d0d0-0000-0000-0000-000000000011");
        UUID other = UUID.fromString("d0d0d0d0-0000-0000-0000-000000000012");
        insert(first, CLINIC, "FAILED", "plantilla real ausente y teléfono 5215500000000", "NOTICE");
        insert(other, OTHER_CLINIC, "FAILED", "error", "NOTICE");

        var logs = new PaymentMessageLogAdapter(jdbc, Clock.fixed(Instant.parse("2026-12-14T15:00:00Z"),
                ZoneId.of("America/Mexico_City"))).findByIntent(CLINIC, INTENT);

        assertEquals(1, logs.size());
        assertEquals(first, logs.get(0).messageId());
        assertEquals("TEMPLATE_MISSING", logs.get(0).failureCode());
        assertEquals(Instant.parse("2026-12-14T15:00:00Z"), logs.get(0).createdAt());
        assertNull(logs.get(0).sentAt());
        Set<String> fields = Arrays.stream(logs.get(0).getClass().getRecordComponents())
                .map(RecordComponent::getName).collect(java.util.stream.Collectors.toSet());
        assertFalse(fields.contains("phone"));
        assertFalse(fields.contains("body"));
        assertFalse(fields.contains("lastError"));
    }

    @Test
    void mapsExpiredProgressQrExpiryAndGenericChannelErrorsToClosedCodes() {
        insert(UUID.fromString("d0d0d0d0-0000-0000-0000-000000000021"), CLINIC, "FAILED",
                "El progreso de emisión ya no está vigente.", "PROGRESS");
        insert(UUID.fromString("d0d0d0d0-0000-0000-0000-000000000022"), CLINIC, "FAILED",
                "El progreso de emisión ya no está vigente.", "QR");
        insert(UUID.fromString("d0d0d0d0-0000-0000-0000-000000000023"), CLINIC, "FAILED", "HTTP 503", "NOTICE");
        insert(UUID.fromString("d0d0d0d0-0000-0000-0000-000000000024"), CLINIC, "FAILED",
                "El QR ya expiró y quedó sin vigencia.", "QR");
        insert(UUID.fromString("d0d0d0d0-0000-0000-0000-000000000025"), CLINIC, "PENDING", null, "NOTICE");
        jdbc.update("UPDATE automation.outbound_messages SET delivery_status = 'FAILED' WHERE id = ?",
                UUID.fromString("d0d0d0d0-0000-0000-0000-000000000025"));
        insert(UUID.fromString("d0d0d0d0-0000-0000-0000-000000000026"), CLINIC, "SENT", null, null);
        var logs = new PaymentMessageLogAdapter(jdbc, Clock.system(ZoneId.of("America/Mexico_City")))
                .findByIntent(CLINIC, INTENT);

        assertEquals(Arrays.asList("PROGRESS_EXPIRED", "QR_EXPIRING", "CHANNEL_ERROR", "QR_EXPIRING", "CHANNEL_ERROR", null),
                logs.stream().map(log -> log.failureCode()).toList());
    }

    private void insert(UUID id, UUID clinicId, String status, String lastError, String kind) {
        jdbc.update("""
                INSERT INTO automation.outbound_messages
                    (id, clinic_id, phone, body, status, created_at, sent_at, payment_intent_id,
                     payment_attempt, attempts, last_error, payment_message_kind)
                VALUES (?, ?, ?, ?, ?, TIMESTAMP '2026-12-14 09:00:00', NULL, ?, 1, 1, ?, ?)
                """, id, clinicId, "5215500000000", "texto privado", status, INTENT, lastError, kind);
    }
}
