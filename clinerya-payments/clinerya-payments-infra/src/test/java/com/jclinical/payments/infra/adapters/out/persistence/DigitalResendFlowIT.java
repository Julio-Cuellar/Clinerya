package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentQrResendRequestedEvent;
import com.jclinical.core.events.PaymentStaffActionProcessedEvent;
import com.jclinical.payments.domain.digital.DigitalPaymentActionException;
import com.jclinical.payments.domain.digital.DigitalPaymentActionsService;
import com.jclinical.payments.domain.digital.PaymentStaffAction;
import com.jclinical.payments.infra.adapters.in.messaging.StaffActionProcessedListener;
import com.jclinical.payments.infra.config.TransactionTemplateAtomic;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integracion A+B con PostgreSQL real: el servicio de reenvio (B) sobre los stores JDBC (A) y la transaccion real.
 * Comprueba las costuras entre frentes: lectura con bloqueo -> politica -> accion -> evento -> cierre por resultado.
 */
@EnabledIfEnvironmentVariable(named = "PAYMENTS_IT_JDBC_URL", matches = ".+")
class DigitalResendFlowIT {
    private static final UUID CLINIC = UUID.fromString("21000000-0000-0000-0000-000000000001");
    private static final UUID INTENT = UUID.fromString("21000000-0000-0000-0000-0000000000a1");
    private static final UUID REQUEST = UUID.fromString("21000000-0000-0000-0000-0000000000b1");
    private static final UUID USER = UUID.fromString("21000000-0000-0000-0000-0000000000c1");
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");
    private JdbcTemplate jdbc;
    private JdbcPaymentStaffActions store;
    private DigitalPaymentActionsService service;
    private TransactionTemplateAtomic atomic;
    private final List<Object[]> published = new ArrayList<>();

    @BeforeEach void setUp() {
        var ds = new DriverManagerDataSource(System.getenv("PAYMENTS_IT_JDBC_URL"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_PASSWORD", ""));
        jdbc = new JdbcTemplate(ds);
        jdbc.update("DELETE FROM payments.payment_staff_actions WHERE clinic_id=?", CLINIC);
        jdbc.update("DELETE FROM payments.payment_intents WHERE id=?", INTENT);
        seedIntent(NOW.plusSeconds(900));
        store = new JdbcPaymentStaffActions(jdbc);
        atomic = new TransactionTemplateAtomic(new DataSourceTransactionManager(ds));
        published.clear();
        service = new DigitalPaymentActionsService(new JdbcResendFacts(jdbc), store, allowAll(), (key, payload) -> published.add(new Object[]{key, payload}),
                atomic, Clock.fixed(NOW, ZoneOffset.UTC), 3, 2);
    }

    @Test void sameKeyIsOneActionOneEventAndTheResultClosesIt() {
        var first = service.requestResend(USER, CLINIC, INTENT, "key-1", 12550L, "paciente no recibio el QR");
        var retry = service.requestResend(USER, CLINIC, INTENT, "key-1", 12550L, "paciente no recibio el QR");

        assertEquals(first.actionId(), retry.actionId());
        assertEquals("REQUESTED", first.status());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM payments.payment_staff_actions WHERE clinic_id=?", Integer.class, CLINIC));
        assertEquals(1, published.size(), "el reintento no publica otro evento");
        assertEquals(DomainEventRoutingKeys.PAYMENT_CODI_RESEND_REQUESTED, published.get(0)[0]);
        var event = (PaymentQrResendRequestedEvent) published.get(0)[1];
        assertEquals(first.actionId(), event.actionId());
        assertEquals(REQUEST, event.requestId());
        assertEquals(NOW.plusSeconds(900), event.qrExpiresAt());

        new StaffActionProcessedListener(store, atomic).onProcessed(new PaymentStaffActionProcessedEvent(
                UUID.randomUUID(), CLINIC, INTENT, first.actionId(), PaymentStaffActionProcessedEvent.ENQUEUED, NOW));
        var done = store.findById(CLINIC, first.actionId()).orElseThrow();
        assertEquals(PaymentStaffAction.Status.COMPLETED, done.status());
        assertEquals("ENQUEUED", done.outcomeCode());
    }

    @Test void rejectsWrongAmountExpiringQrAndTheSecondResendInsideTwoMinutes() {
        assertEquals("AMOUNT_MISMATCH", reasonOf(() -> service.requestResend(USER, CLINIC, INTENT, "key-a", 100L, null)));

        service.requestResend(USER, CLINIC, INTENT, "key-b", 12550L, null);
        var limited = assertThrows(DigitalPaymentActionException.class, () -> service.requestResend(USER, CLINIC, INTENT, "key-c", 12550L, null));
        assertEquals("RESEND_RATE_LIMITED", limited.reason());
        assertEquals(DigitalPaymentActionException.Category.RATE_LIMITED, limited.category());

        jdbc.update("DELETE FROM payments.payment_staff_actions WHERE clinic_id=?", CLINIC);
        jdbc.update("UPDATE payments.payment_intents SET expires_at=? WHERE id=?", java.sql.Timestamp.from(NOW.plusSeconds(90)), INTENT);
        assertEquals("QR_EXPIRING", reasonOf(() -> service.requestResend(USER, CLINIC, INTENT, "key-d", 12550L, null)));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM payments.payment_staff_actions WHERE clinic_id=?", Integer.class, CLINIC));
    }

    @Test void aPaidIntentOrAnotherClinicNeverGetsAResend() {
        jdbc.update("INSERT INTO payments.payment_transactions (transaction_id, intent_id, clinic_id, charge_id, amount_cents, currency, paid_at, transaction_class, source) " +
                "VALUES ('tx-flow', ?, ?, 'charge-flow', 12550, 'MXN', ?, 'PRIMARY', 'WEBHOOK')", INTENT, CLINIC, java.sql.Timestamp.from(NOW));
        try {
            assertEquals("ALREADY_PAID", reasonOf(() -> service.requestResend(USER, CLINIC, INTENT, "key-e", 12550L, null)));
            assertEquals("NOT_FOUND", reasonOf(() -> service.requestResend(USER, UUID.randomUUID(), INTENT, "key-f", 12550L, null)));
            assertTrue(published.isEmpty());
        } finally {
            jdbc.update("DELETE FROM payments.payment_transactions WHERE transaction_id='tx-flow'");
        }
    }

    private static com.jclinical.payments.domain.digital.DigitalPaymentsPermissionPort allowAll() {
        return new com.jclinical.payments.domain.digital.DigitalPaymentsPermissionPort() {
            @Override public boolean canView(UUID userId, UUID clinicId) { return true; }
            @Override public boolean canManage(UUID userId, UUID clinicId) { return true; }
        };
    }

    private static String reasonOf(Runnable call) {
        return assertThrows(DigitalPaymentActionException.class, call::run).reason();
    }

    private void seedIntent(Instant expiresAt) {
        jdbc.update("INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, hold_id, patient_id, patient_hmac, " +
                "channel, status, amount_cents, attempt_number, max_reissues, pey_charge_id, qr_payload, expires_at, created_at, updated_at) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, 'QR', 'ISSUED', 12550, 1, 0, 'charge-flow', 'never-read-here', ?, ?, ?)",
                INTENT, CLINIC, UUID.randomUUID(), REQUEST, UUID.randomUUID(), UUID.randomUUID(), "a".repeat(64),
                java.sql.Timestamp.from(expiresAt), java.sql.Timestamp.from(NOW), java.sql.Timestamp.from(NOW));
    }
}
