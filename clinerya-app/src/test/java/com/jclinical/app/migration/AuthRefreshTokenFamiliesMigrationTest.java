package com.jclinical.app.migration;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthRefreshTokenFamiliesMigrationTest {

    @Test
    void migrationCreatesAnIdempotentFamilyRevocationTableAndExpiryIndex() throws IOException {
        var migration = getClass().getClassLoader().getResourceAsStream(
                "db/migration/V20261211_1100__auth_refresh_token_families.sql");
        assertNotNull(migration);

        String sql;
        try (migration) {
            sql = new String(migration.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS core.revoked_refresh_families"));
        assertTrue(sql.contains("family_id UUID PRIMARY KEY"));
        assertTrue(sql.contains("expires_at TIMESTAMP NOT NULL"));
        assertTrue(sql.contains("revoked_at TIMESTAMP NOT NULL DEFAULT NOW()"));
        assertTrue(sql.contains("CREATE INDEX IF NOT EXISTS idx_revoked_refresh_families_expires_at"));
    }
}
