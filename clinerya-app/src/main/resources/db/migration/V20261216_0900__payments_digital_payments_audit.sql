-- CLINYA-3 DP-A: evidencia técnica sin datos sensibles y bitácora de estados.
-- La evidencia se conserva cinco años; la depuración queda para una fase posterior.

CREATE TABLE payments.pey_call_evidence (
    id UUID PRIMARY KEY,
    clinic_id UUID NOT NULL,
    intent_id UUID REFERENCES payments.payment_intents(id) ON DELETE SET NULL,
    operation VARCHAR(20) NOT NULL,
    started_at TIMESTAMPTZ NOT NULL,
    duration_ms BIGINT NOT NULL,
    http_status INTEGER,
    outcome VARCHAR(20) NOT NULL,
    cause_code VARCHAR(40),
    error_excerpt VARCHAR(300),
    response_fields VARCHAR(500),
    exception_type VARCHAR(100),
    charge_ref_last4 VARCHAR(4),
    CONSTRAINT ck_pey_call_evidence_operation CHECK (operation IN ('CREATE_QR','CREATE_PUSH','LOOKUP_QR','LOOKUP_TX')),
    CONSTRAINT ck_pey_call_evidence_outcome CHECK (outcome IN ('ACCEPTED','REJECTED','UNKNOWN','FOUND','NOT_FOUND','INCONCLUSIVE')),
    CONSTRAINT ck_pey_call_evidence_duration CHECK (duration_ms >= 0),
    CONSTRAINT ck_pey_call_evidence_http_status CHECK (http_status IS NULL OR http_status BETWEEN 100 AND 599)
);
COMMENT ON TABLE payments.pey_call_evidence IS 'Metadatos redactados de cada llamada a Pey; retención prevista de cinco años.';
COMMENT ON COLUMN payments.pey_call_evidence.error_excerpt IS 'Extracto de error redactado, en una línea y hasta 300 caracteres.';
COMMENT ON COLUMN payments.pey_call_evidence.response_fields IS 'Solo nombres de campos de una respuesta 2xx ilegible.';
CREATE INDEX idx_pey_call_evidence_intent_started ON payments.pey_call_evidence (intent_id, started_at);
CREATE INDEX idx_pey_call_evidence_clinic_started ON payments.pey_call_evidence (clinic_id, started_at DESC);

CREATE TABLE payments.payment_intent_status_log (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    intent_id UUID NOT NULL REFERENCES payments.payment_intents(id) ON DELETE CASCADE,
    clinic_id UUID NOT NULL,
    from_status VARCHAR(20),
    to_status VARCHAR(20) NOT NULL,
    failure_reason VARCHAR(100),
    changed_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    backfilled BOOLEAN NOT NULL DEFAULT FALSE
);
COMMENT ON TABLE payments.payment_intent_status_log IS 'Bitácora inmutable de cambios de estado de los intentos de pago.';
CREATE INDEX idx_payment_intent_status_log_intent ON payments.payment_intent_status_log (intent_id, changed_at, id);
CREATE INDEX idx_payment_intent_status_log_clinic ON payments.payment_intent_status_log (clinic_id, changed_at DESC);

CREATE OR REPLACE FUNCTION payments.log_payment_intent_status_change()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO payments.payment_intent_status_log
        (intent_id, clinic_id, from_status, to_status, failure_reason, backfilled)
    VALUES
        (NEW.id, NEW.clinic_id, CASE WHEN TG_OP = 'INSERT' THEN NULL ELSE OLD.status END,
         NEW.status, NEW.failure_reason, FALSE);
    RETURN NEW;
END;
$$;
COMMENT ON FUNCTION payments.log_payment_intent_status_change() IS 'Registra cambios de estado sin modificar el intento.';

CREATE TRIGGER trg_payment_intent_status_log_insert
AFTER INSERT ON payments.payment_intents
FOR EACH ROW
EXECUTE FUNCTION payments.log_payment_intent_status_change();

CREATE TRIGGER trg_payment_intent_status_log_update
AFTER UPDATE OF status ON payments.payment_intents
FOR EACH ROW
WHEN (OLD.status IS DISTINCT FROM NEW.status)
EXECUTE FUNCTION payments.log_payment_intent_status_change();

-- Respaldo idempotente para intents que ya existían antes de crear el trigger.
INSERT INTO payments.payment_intent_status_log
    (intent_id, clinic_id, from_status, to_status, failure_reason, changed_at, backfilled)
SELECT pi.id, pi.clinic_id, NULL, pi.status, pi.failure_reason, pi.created_at, TRUE
  FROM payments.payment_intents pi
 WHERE NOT EXISTS (
       SELECT 1 FROM payments.payment_intent_status_log l
        WHERE l.intent_id = pi.id AND l.backfilled = TRUE
   );

CREATE INDEX idx_payment_intents_clinic_status_created
    ON payments.payment_intents (clinic_id, status, created_at DESC);
CREATE INDEX idx_payment_intents_clinic_patient_created
    ON payments.payment_intents (clinic_id, patient_id, created_at DESC);
