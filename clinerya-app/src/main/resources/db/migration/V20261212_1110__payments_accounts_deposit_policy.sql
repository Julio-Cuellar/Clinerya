-- CLINYA-56 (B2) · M1 del modulo de pagos: cuenta de Pey por clinica y politica de anticipo.
-- Propietario: modulo payments (esquema payments). Sin llaves foraneas hacia otros modulos
-- (regla 1.6): clinic_id y cash_bank_account_id son ids de correlacion. Montos en centavos (BIGINT).
-- Sin secretos: api_key_ref es solo una referencia al almacen de secretos, nunca la llave.
--
-- Objetos:
--   * payments.clinic_pey_accounts : una cuenta de Pey por clinica (clinic_id PK) con la cuenta
--                                    bancaria CoDi de Accounting (cash_bank_account_id) que B10 envia
--                                    para no cargar a "Bancos" generico y poder conciliar.
--   * payments.deposit_policies    : politica de anticipo por clinica (clinic_id PK): activa o no,
--                                    modo FIXED (centavos) o PERCENT (puntos base) y qr_ttl_seconds,
--                                    la vigencia pedida a Pey para el QR. El tope de qr_ttl (vigencia
--                                    maxima de Pey) y el limite CoDi son configuracion, no columnas.
--
-- Reversion (se pierde la configuracion; exportarla antes si ya hay clinicas configuradas):
--   BEGIN;
--   DROP TABLE payments.deposit_policies;
--   DROP TABLE payments.clinic_pey_accounts;
--   DELETE FROM flyway_schema_history WHERE version = '20261212.1110';
--   COMMIT;

CREATE SCHEMA IF NOT EXISTS payments;

CREATE TABLE payments.clinic_pey_accounts (
    clinic_id            UUID PRIMARY KEY,
    pey_account_ref      VARCHAR(100) NOT NULL,
    cash_bank_account_id UUID         NOT NULL,
    api_key_ref          VARCHAR(200),
    active               BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version              BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ck_clinic_pey_accounts_account_ref CHECK (
        pey_account_ref <> '' AND pey_account_ref = btrim(pey_account_ref)),
    CONSTRAINT ck_clinic_pey_accounts_key_ref CHECK (
        api_key_ref IS NULL OR btrim(api_key_ref) <> '')
);

-- Una cuenta de Pey pertenece a una sola clinica (el webhook valida "cuenta de la clinica").
CREATE UNIQUE INDEX ux_clinic_pey_accounts_pey_account
    ON payments.clinic_pey_accounts (pey_account_ref);

CREATE TABLE payments.deposit_policies (
    clinic_id            UUID PRIMARY KEY,
    enabled              BOOLEAN      NOT NULL DEFAULT FALSE,
    mode                 VARCHAR(10)  NOT NULL,
    fixed_amount_cents   BIGINT,
    percent_basis_points INTEGER,
    qr_ttl_seconds       INTEGER      NOT NULL,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version              BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ck_deposit_policies_mode CHECK (mode IN ('FIXED', 'PERCENT')),
    CONSTRAINT ck_deposit_policies_qr_ttl CHECK (qr_ttl_seconds > 0),
    -- Cada modo lleva solo su dato: monto positivo en centavos, o puntos base de 1 a 10 000 (100 %).
    CONSTRAINT ck_deposit_policies_amount CHECK (
        (mode = 'FIXED' AND fixed_amount_cents IS NOT NULL AND fixed_amount_cents > 0
            AND percent_basis_points IS NULL)
        OR (mode = 'PERCENT' AND percent_basis_points IS NOT NULL AND percent_basis_points BETWEEN 1 AND 10000
            AND fixed_amount_cents IS NULL))
);
