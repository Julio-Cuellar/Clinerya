-- Bitacora de cada cambio de plan de una clinica.
CREATE TABLE billing.entitlement_audit (
    id                  UUID PRIMARY KEY,
    clinic_id           UUID         NOT NULL,
    from_plan           VARCHAR(20),
    from_status         VARCHAR(20),
    to_plan             VARCHAR(20)  NOT NULL,
    to_status           VARCHAR(20)  NOT NULL,
    extra_users         INTEGER      NOT NULL,
    extra_storage_bytes BIGINT       NOT NULL,
    actor_user_id       UUID,
    reason              VARCHAR(500),
    occurred_at         TIMESTAMPTZ  NOT NULL
);

CREATE INDEX idx_entitlement_audit_clinic ON billing.entitlement_audit (clinic_id, occurred_at DESC);
