-- Objetivo: registrar cambios y pruebas de conexión de Pey por clínica sin almacenar valores de configuración.
-- Objetos: payments.pey_settings_audit y su índice por clínica e instante.
-- Reversión manual: DROP TABLE payments.pey_settings_audit; elimina también el índice y la bitácora almacenada.

CREATE TABLE payments.pey_settings_audit (
    id UUID PRIMARY KEY,
    clinic_id UUID NOT NULL,
    user_id UUID NOT NULL,
    action TEXT NOT NULL CHECK (action IN (
        'CREDENTIALS_UPDATED',
        'ACCOUNT_UPDATED',
        'SECRET_REMOVED_API_KEY',
        'SECRET_REMOVED_WEBHOOK_SECRET',
        'WEBHOOK_KEY_ROTATED',
        'CONNECTION_TESTED'
    )),
    at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_pey_settings_audit_clinic_at
    ON payments.pey_settings_audit (clinic_id, at DESC);
