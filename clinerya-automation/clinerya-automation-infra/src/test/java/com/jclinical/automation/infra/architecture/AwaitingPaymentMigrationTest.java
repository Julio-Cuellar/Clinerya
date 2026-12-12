package com.jclinical.automation.infra.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * M5 (regla 1.7): la migracion de Automation esta documentada (objetivo, objetos, reversion), no usa llaves
 * foraneas hacia otros modulos y contiene todo lo que el plan exige. La prueba contra una base real la hace
 * tools/migrations/automation_m5_schema_test.sh (requiere PostgreSQL); aqui se valida el texto.
 */
class AwaitingPaymentMigrationTest {

    private static final Path MIGRATION = Path.of("..", "..", "clinerya-app", "src", "main", "resources", "db", "migration",
            "V20261212_1000__automation_awaiting_payment.sql");

    @Test
    void theMigrationDocumentsObjectiveObjectsAndReversal() throws IOException {
        String sql = Files.readString(MIGRATION);

        assertTrue(Pattern.compile("(?im)^--.*objetivo").matcher(sql).find(), "falta el objetivo");
        assertTrue(Pattern.compile("(?im)^--.*objetos").matcher(sql).find(), "faltan los objetos");
        assertTrue(Pattern.compile("(?im)^--.*reversi").matcher(sql).find(), "falta la reversion");
    }

    @Test
    void theStatusConstraintAdmitsThePaymentStatesAndTheColumnFitsThem() throws IOException {
        String sql = normalized();

        for (String status : new String[] {"AWAITING_PAYMENT", "PAYMENT_FAILED", "PAYMENT_BOOKING_FAILED"}) {
            assertTrue(sql.contains("'" + status + "'"), status);
        }
        assertTrue(sql.contains("ALTER COLUMN status TYPE varchar(30)"), "PAYMENT_BOOKING_FAILED mide 22 caracteres");
        assertTrue(sql.contains("DROP CONSTRAINT IF EXISTS ck_appointment_requests_status"));
    }

    @Test
    void theRequestGetsTheBoundTheAdoptionFlagTheActiveIntentAndTheDeposit() throws IOException {
        String sql = normalized();

        assertTrue(sql.contains("ADD COLUMN IF NOT EXISTS valid_until timestamptz"));
        assertTrue(sql.contains("ADD COLUMN IF NOT EXISTS payment_event_adopted boolean NOT NULL DEFAULT FALSE"));
        assertTrue(sql.contains("ADD COLUMN IF NOT EXISTS active_intent_id uuid"));
        assertTrue(sql.contains("ADD COLUMN IF NOT EXISTS active_attempt integer NOT NULL DEFAULT 0"));
        assertTrue(sql.contains("ADD COLUMN IF NOT EXISTS deposit_cents bigint"));
        assertTrue(sql.contains("ck_appointment_requests_deposit CHECK (deposit_cents IS NULL OR deposit_cents > 0)"));
    }

    @Test
    void theInboxTableExistsWithoutForeignKeys() throws IOException {
        String sql = normalized();

        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS automation.consumed_events"));
        assertTrue(sql.contains("event_id uuid PRIMARY KEY"));
        assertTrue(sql.contains("created_at timestamptz NOT NULL DEFAULT now()"));
        assertTrue(!sql.toUpperCase().contains("REFERENCES"), "regla 1.6: sin FK entre modulos");
    }

    @Test
    void theSweepHasAPartialIndexOnThePredicateOfI12() throws IOException {
        String sql = normalized();

        assertTrue(sql.contains("ON automation.appointment_requests (valid_until)"));
        assertTrue(sql.contains("WHERE status = 'AWAITING_PAYMENT' AND payment_event_adopted = FALSE"));
    }

    private static String normalized() throws IOException {
        return Files.readString(MIGRATION).replaceAll("(?m)--.*$", "").replaceAll("\\s+", " ");
    }
}
