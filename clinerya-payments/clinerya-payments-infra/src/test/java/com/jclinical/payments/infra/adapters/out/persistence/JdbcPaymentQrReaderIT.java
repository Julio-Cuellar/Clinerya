package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.core.payments.PaymentQr;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A4b contra PostgreSQL real: el lector del QR de {@code payment_intents}. Opcional: solo corre con
 * {@code PAYMENTS_IT_JDBC_URL} (y {@code PAYMENTS_IT_JDBC_USER}/{@code PAYMENTS_IT_JDBC_PASSWORD}); usar una base
 * desechable con las migraciones aplicadas (borra los intents). Correr con {@code -Dtest=JdbcPaymentQrReaderIT}.
 */
@EnabledIfEnvironmentVariable(named = "PAYMENTS_IT_JDBC_URL", matches = ".+")
class JdbcPaymentQrReaderIT {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID OTHER_CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000002");
    private static final String QR = "00020101021226codi-qr-0123456789";
    private static final Instant EXPIRES = Instant.parse("2026-12-14T16:00:00Z");

    private JdbcTemplate jdbc;
    private JdbcPaymentQrReader reader;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("PAYMENTS_IT_JDBC_URL"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_PASSWORD", "")));
        jdbc.update("DELETE FROM payments.fraud_reviews");
        jdbc.update("DELETE FROM payments.payment_transactions");
        jdbc.update("DELETE FROM payments.payment_intents");
        reader = new JdbcPaymentQrReader(jdbc);
    }

    private UUID intent(UUID clinic, String status, int attempt, long cents, String qr, Instant expiresAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, patient_id,
                    patient_hmac, channel, status, amount_cents, attempt_number, qr_payload, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, clinic, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "a".repeat(64),
                qr == null ? "PUSH" : "QR", status, cents, attempt, qr,
                expiresAt == null ? null : OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC));
        return id;
    }

    @Test
    void anIssuedIntentWithQrIsReadBackWithAmountAttemptAndExpiry() {
        UUID id = intent(CLINIC, "ISSUED", 2, 50_000L, QR, EXPIRES);

        Optional<PaymentQr> found = reader.findQr(CLINIC, id);

        assertTrue(found.isPresent());
        assertEquals(id, found.get().intentId());
        assertEquals(2, found.get().attemptNumber());
        assertEquals(QR, found.get().qrPayload());
        assertEquals(EXPIRES, found.get().expiresAt());
        assertEquals(50_000L, found.get().amountCents());
        assertFalse(found.get().toString().contains(QR));
    }

    @Test
    void theStoredImageComesBackAsBytesAndAnIntentWithoutImageReturnsNull() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 9, 8, 7};
        UUID withImage = intent(CLINIC, "ISSUED", 1, 50_000L, QR, EXPIRES);
        jdbc.update("UPDATE payments.payment_intents SET qr_image = ? WHERE id = ?", png, withImage);
        UUID withoutImage = intent(CLINIC, "ISSUED", 1, 50_000L, QR, EXPIRES);

        assertTrue(java.util.Arrays.equals(png, reader.findQr(CLINIC, withImage).orElseThrow().qrImagePng()));
        assertNull(reader.findQr(CLINIC, withoutImage).orElseThrow().qrImagePng());
    }

    @Test
    void aMissingExpiryComesBackAsNull() {
        UUID id = intent(CLINIC, "ISSUED", 1, 100L, QR, null);

        assertNull(reader.findQr(CLINIC, id).orElseThrow().expiresAt());
    }

    @Test
    void anotherClinicNeverReadsTheQr() {
        UUID id = intent(CLINIC, "ISSUED", 1, 50_000L, QR, EXPIRES);

        assertTrue(reader.findQr(OTHER_CLINIC, id).isEmpty());
    }

    @Test
    void onlyIssuedIntentsExposeTheirQr() {
        for (String status : new String[]{"ISSUING", "UNKNOWN", "EXPIRED", "CANCELLED", "REVIEW_REQUIRED", "CLOSED", "ISSUE_FAILED"}) {
            UUID id = intent(CLINIC, status, 1, 50_000L, QR, EXPIRES);
            assertTrue(reader.findQr(CLINIC, id).isEmpty(), status);
        }
        UUID paid = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, patient_id,
                    patient_hmac, channel, status, amount_cents, attempt_number, qr_payload, paid_amount_cents, paid_at)
                VALUES (?, ?, ?, ?, ?, ?, 'QR', 'PAID', 50000, 1, ?, 50000, now())
                """, paid, CLINIC, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "a".repeat(64), QR);
        assertTrue(reader.findQr(CLINIC, paid).isEmpty());
    }

    @Test
    void anIssuedIntentWithoutQrTextIsNotFound() {
        UUID id = intent(CLINIC, "ISSUED", 1, 50_000L, null, EXPIRES);

        assertTrue(reader.findQr(CLINIC, id).isEmpty());
    }

    @Test
    void anUnknownIntentIsNotFound() {
        assertTrue(reader.findQr(CLINIC, UUID.randomUUID()).isEmpty());
    }

    @Test
    void readingNeverChangesTheRow() {
        UUID id = intent(CLINIC, "ISSUED", 1, 50_000L, QR, EXPIRES);
        Long before = jdbc.queryForObject("SELECT version FROM payments.payment_intents WHERE id = ?", Long.class, id);

        reader.findQr(CLINIC, id);
        reader.findQr(CLINIC, id);

        assertEquals(before, jdbc.queryForObject("SELECT version FROM payments.payment_intents WHERE id = ?", Long.class, id));
    }
}
