-- CLINYA-2 (M-casos) · Ledger append-only de transacciones, casos de revision con bitacora y
-- reembolsos. Plan v4.19, §4, §5 (M-casos), E2, E3, F-06, F-09. Tareas B14 (CLINYA-75) y B11 (CLINYA-77).
-- Propietario: modulo payments (esquema payments). Referencias a otros modulos por id, sin llaves
-- foraneas (regla 1.6); las FK de abajo son internas al modulo (como fraud_reviews -> payment_intents).
-- Montos en centavos (BIGINT, I1); instantes en TIMESTAMPTZ (UTC, I11). Sin PII (I9): las notas las
-- escribe un administrador y no deben incluir datos personales del paciente.
--
-- Objetos:
--   * payments.payment_transactions     : ledger APPEND-ONLY. transaction_id unico (PK); clase
--                                         PRIMARY / DUPLICATE / LATE; a lo sumo una PRIMARY por intent.
--                                         Nunca se actualiza ni se borra: el codigo no tiene ese camino
--                                         (el repositorio no usa triggers; ver "Decisiones" en
--                                         docs/migraciones-payments.md).
--   * payments.payment_review_cases     : casos de revision. Unicos por (transaction_id, case_type) y,
--                                         sin transaccion, por (intent_id, case_type). Un caso con
--                                         transaccion no se resuelve sin disposicion contable.
--   * payments.payment_review_case_log  : bitacora append-only de cada caso.
--   * payments.payment_refunds          : reembolsos fuera del ledger; llave idempotente unica.
--   * payments.payment_refund_history   : historial de estados de cada reembolso.
--   * Backfill idempotente de las transacciones PRIMARY desde payment_intents (columnas pey_*, M2).
--     El reproceso de la bandeja M3 (las secundarias de Gate 1) NO es SQL: lo hace
--     LedgerReprocessService (ver docs/migraciones-payments.md y tools/migrations/payments_m_casos_check.sql).
--
-- Reversion (borra el ledger, los casos y los reembolsos: exportar antes si ya hay cobros reales):
--   BEGIN;
--   DROP TABLE payments.payment_refund_history;
--   DROP TABLE payments.payment_refunds;
--   DROP TABLE payments.payment_review_case_log;
--   DROP TABLE payments.payment_review_cases;
--   DROP TABLE payments.payment_transactions;
--   DELETE FROM flyway_schema_history WHERE version = '20261212.1400';
--   COMMIT;

CREATE TABLE payments.payment_transactions (
    transaction_id     VARCHAR(100) PRIMARY KEY,
    intent_id          UUID         NOT NULL REFERENCES payments.payment_intents (id),
    clinic_id          UUID         NOT NULL,
    charge_id          VARCHAR(100) NOT NULL,
    amount_cents       BIGINT       NOT NULL,
    currency           CHAR(3)      NOT NULL,
    paid_at            TIMESTAMPTZ  NOT NULL,
    transaction_class  VARCHAR(10)  NOT NULL,
    source             VARCHAR(20)  NOT NULL,
    recorded_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_payment_transactions_amount CHECK (amount_cents >= 0),
    CONSTRAINT ck_payment_transactions_currency CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT ck_payment_transactions_class CHECK (transaction_class IN ('PRIMARY', 'DUPLICATE', 'LATE')),
    CONSTRAINT ck_payment_transactions_source CHECK (source IN ('WEBHOOK', 'BACKFILL_INTENT', 'REPROCESS_INBOX'))
);

-- Dos pagos distintos del mismo cobro: solo uno es PRIMARY (E2); el otro entra como DUPLICATE.
CREATE UNIQUE INDEX ux_payment_transactions_primary_intent
    ON payments.payment_transactions (intent_id) WHERE transaction_class = 'PRIMARY';
CREATE INDEX idx_payment_transactions_intent ON payments.payment_transactions (intent_id);
CREATE INDEX idx_payment_transactions_charge ON payments.payment_transactions (charge_id);

CREATE TABLE payments.payment_review_cases (
    id                     UUID PRIMARY KEY,
    clinic_id              UUID          NOT NULL,
    intent_id              UUID          NOT NULL REFERENCES payments.payment_intents (id),
    transaction_id         VARCHAR(100)  REFERENCES payments.payment_transactions (transaction_id),
    case_type              VARCHAR(30)   NOT NULL,
    status                 VARCHAR(10)   NOT NULL DEFAULT 'OPEN',
    accounting_disposition VARCHAR(30),
    note                   VARCHAR(1000),
    opened_at              TIMESTAMPTZ   NOT NULL DEFAULT now(),
    resolved_at            TIMESTAMPTZ,
    resolution_note        VARCHAR(1000),
    updated_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version                BIGINT        NOT NULL DEFAULT 0,
    -- Solo el formato: B9/B12 pueden agregar tipos sin otra migracion.
    CONSTRAINT ck_payment_review_cases_type CHECK (case_type ~ '^[A-Z][A-Z0-9_]*$'),
    CONSTRAINT ck_payment_review_cases_status CHECK (status IN ('OPEN', 'RESOLVED')),
    CONSTRAINT ck_payment_review_cases_disposition CHECK (accounting_disposition IS NULL OR accounting_disposition IN (
        'TICKET_AND_ENTRY', 'TRANSITORY_ACCOUNT', 'MANUAL_PROCEDURE', 'REFUND')),
    -- Resolver exige fecha, nota y, si el caso tiene dinero, disposicion contable.
    CONSTRAINT ck_payment_review_cases_resolved CHECK (
        status = 'OPEN'
        OR (resolved_at IS NOT NULL AND resolution_note IS NOT NULL
            AND (transaction_id IS NULL OR accounting_disposition IS NOT NULL)))
);

-- Unicidad por transaccion (E2, F-09): un replay nunca duplica el caso.
CREATE UNIQUE INDEX ux_payment_review_cases_transaction
    ON payments.payment_review_cases (transaction_id, case_type) WHERE transaction_id IS NOT NULL;
-- Casos sin dinero (p. ej. FRAUD_TIMEOUT sin pago): uno por intent y tipo (F-06).
CREATE UNIQUE INDEX ux_payment_review_cases_intent_type
    ON payments.payment_review_cases (intent_id, case_type) WHERE transaction_id IS NULL;
CREATE INDEX idx_payment_review_cases_clinic_status
    ON payments.payment_review_cases (clinic_id, status, opened_at);
CREATE INDEX idx_payment_review_cases_intent ON payments.payment_review_cases (intent_id);

CREATE TABLE payments.payment_review_case_log (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    case_id         UUID          NOT NULL REFERENCES payments.payment_review_cases (id),
    action          VARCHAR(40)   NOT NULL,
    actor_staff_id  UUID,
    actor_role      VARCHAR(20),
    from_status     VARCHAR(20),
    to_status       VARCHAR(20),
    note            VARCHAR(1000),
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ck_payment_review_case_log_action CHECK (action ~ '^[A-Z][A-Z0-9_]*$')
);
CREATE INDEX idx_payment_review_case_log_case ON payments.payment_review_case_log (case_id, id);

CREATE TABLE payments.payment_refunds (
    refund_id          UUID PRIMARY KEY,
    idempotency_key    VARCHAR(100)  NOT NULL,
    transaction_id     VARCHAR(100)  NOT NULL REFERENCES payments.payment_transactions (transaction_id),
    amount_cents       BIGINT        NOT NULL,
    currency           CHAR(3)       NOT NULL,
    refunded_at        TIMESTAMPTZ   NOT NULL,
    external_reference VARCHAR(100),
    actor_staff_id     UUID          NOT NULL,
    status             VARCHAR(10)   NOT NULL DEFAULT 'REQUESTED',
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ux_payment_refunds_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT ck_payment_refunds_amount CHECK (amount_cents > 0),
    CONSTRAINT ck_payment_refunds_currency CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT ck_payment_refunds_status CHECK (status IN ('REQUESTED', 'COMPLETED', 'FAILED')),
    CONSTRAINT ck_payment_refunds_completed CHECK (status <> 'COMPLETED' OR external_reference IS NOT NULL)
);
CREATE INDEX idx_payment_refunds_transaction ON payments.payment_refunds (transaction_id);

CREATE TABLE payments.payment_refund_history (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    refund_id       UUID         NOT NULL REFERENCES payments.payment_refunds (refund_id),
    status          VARCHAR(10)  NOT NULL,
    actor_staff_id  UUID,
    note            VARCHAR(1000),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_payment_refund_history_status CHECK (status IN ('REQUESTED', 'COMPLETED', 'FAILED'))
);
CREATE INDEX idx_payment_refund_history_refund ON payments.payment_refund_history (refund_id, id);

-- Backfill idempotente de las transacciones PRIMARY: en Gate 1, B9 guardo el cobro primario en las
-- columnas pey_* de payment_intents. Solo se copian filas completas (id de transaccion, cobro,
-- monto y fecha de pago); las incompletas las lista payments_m_casos_check.sql. Repetirlo no duplica
-- (ON CONFLICT DO NOTHING sobre el PK y sobre el unico de PRIMARY por intent).
INSERT INTO payments.payment_transactions
    (transaction_id, intent_id, clinic_id, charge_id, amount_cents, currency, paid_at, transaction_class, source)
SELECT i.pey_transaction_id, i.id, i.clinic_id, i.pey_charge_id, i.paid_amount_cents, i.currency, i.paid_at,
       'PRIMARY', 'BACKFILL_INTENT'
FROM payments.payment_intents i
WHERE i.pey_transaction_id IS NOT NULL
  AND i.pey_charge_id IS NOT NULL
  AND i.paid_amount_cents IS NOT NULL
  AND i.paid_at IS NOT NULL
ON CONFLICT DO NOTHING;
