-- Plan asignado a cada clinica. Una clinica sin fila no tiene plan (acceso denegado).
-- No hay relleno de clinicas existentes: no hay clinicas en produccion que migrar.
CREATE SCHEMA IF NOT EXISTS billing;

-- clinic_id referencia clinics.clinics sin FK: cada modulo es dueno de su esquema.
CREATE TABLE billing.clinic_entitlements (
    clinic_id           UUID PRIMARY KEY,
    plan_code           VARCHAR(20)  NOT NULL CHECK (plan_code IN ('PLUS', 'PRO', 'MAX')),
    status              VARCHAR(20)  NOT NULL CHECK (status IN ('ACTIVE', 'GRACE', 'LAPSED')),
    extra_users         INTEGER      NOT NULL DEFAULT 0 CHECK (extra_users >= 0),
    extra_storage_bytes BIGINT       NOT NULL DEFAULT 0 CHECK (extra_storage_bytes >= 0),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Suma de almacenamiento por clinica (limite de plan).
CREATE INDEX IF NOT EXISTS idx_attachments_clinic_id ON attachments.attachments (clinic_id);
