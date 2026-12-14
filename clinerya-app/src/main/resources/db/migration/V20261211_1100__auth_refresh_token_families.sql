-- CLINYA-92 punto 3: revocación persistente de familias de refresh tokens.
-- Los refresh comparten una familia al rotar; ante reuso fuera de la gracia o logout,
-- revocar la familia invalida todos sus descendientes hasta que termine su vigencia.
CREATE TABLE IF NOT EXISTS core.revoked_refresh_families (
    family_id UUID PRIMARY KEY,
    expires_at TIMESTAMP NOT NULL,
    revoked_at TIMESTAMP NOT NULL DEFAULT NOW()
);

-- Permite al purgado horario eliminar las familias cuya vigencia terminó.
CREATE INDEX IF NOT EXISTS idx_revoked_refresh_families_expires_at
    ON core.revoked_refresh_families (expires_at);
