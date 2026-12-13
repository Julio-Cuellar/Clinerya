-- CLINYA-2 F1: credenciales de Pey por clinica. Propietario: modulo payments, sin llaves foraneas.
--
-- Objetivo: guardar la API key y el secreto del webhook cifrados, con una clave de URL unica por
-- clinica y una huella SHA-256 unica para evitar que dos clinicas usen la misma API key.
--
-- Objetos:
--   * payments.clinic_pey_credentials: una fila por clinica, instantes TIMESTAMPTZ.
--   * payments.clinic_pey_accounts: pey_account_ref opcional; se retira api_key_ref.
--
-- Reversion (borra las credenciales y no recupera los valores antiguos de api_key_ref).
-- Antes de revertir, completar pey_account_ref con una referencia valida para cada fila nula.
--   BEGIN;
--   ALTER TABLE payments.clinic_pey_accounts ALTER COLUMN pey_account_ref SET NOT NULL;
--   ALTER TABLE payments.clinic_pey_accounts ADD COLUMN api_key_ref VARCHAR(200),
--       ADD CONSTRAINT ck_clinic_pey_accounts_key_ref CHECK (api_key_ref IS NULL OR btrim(api_key_ref) <> '');
--   DROP TABLE payments.clinic_pey_credentials;
--   DELETE FROM flyway_schema_history WHERE version = '20261214.0900';
--   COMMIT;

CREATE TABLE payments.clinic_pey_credentials (
    clinic_id              UUID PRIMARY KEY,
    api_key_enc            TEXT,
    webhook_secret_enc     TEXT,
    webhook_key            VARCHAR(80) COLLATE "C" NOT NULL,
    api_key_fingerprint    CHAR(64),
    connection_verified_at TIMESTAMPTZ,
    webhook_verified_at    TIMESTAMPTZ,
    updated_by             UUID,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    version                BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_clinic_pey_credentials_webhook_key_len CHECK (char_length(webhook_key) >= 32),
    CONSTRAINT ck_clinic_pey_credentials_api_key_pair CHECK (
        (api_key_enc IS NULL) = (api_key_fingerprint IS NULL))
);

CREATE UNIQUE INDEX ux_clinic_pey_credentials_webhook_key
    ON payments.clinic_pey_credentials (webhook_key);

CREATE UNIQUE INDEX ux_clinic_pey_credentials_fingerprint
    ON payments.clinic_pey_credentials (api_key_fingerprint)
    WHERE api_key_fingerprint IS NOT NULL;

ALTER TABLE payments.clinic_pey_accounts
    ALTER COLUMN pey_account_ref DROP NOT NULL,
    DROP CONSTRAINT ck_clinic_pey_accounts_key_ref,
    DROP COLUMN api_key_ref;
