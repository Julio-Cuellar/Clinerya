package com.jclinical.app.migration;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CashTicketFullyPaidMigrationTest {

    @Test
    void migrationIsIdempotentAndDocumentsHistoricalTicketAssumption() throws IOException {
        var migration = getClass().getClassLoader().getResourceAsStream(
                "db/migration/V20261211_0930__cash_ticket_fully_paid_for_voids.sql");
        assertNotNull(migration);

        String sql;
        try (migration) {
            sql = new String(migration.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertTrue(sql.contains("ADD COLUMN IF NOT EXISTS fully_paid boolean NOT NULL DEFAULT TRUE;"));
        assertTrue(sql.contains("no se reconstruye el dato") && sql.contains("por texto"));
    }
}
