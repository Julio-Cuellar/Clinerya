package com.jclinical.billing.domain.ports.out;

import com.jclinical.billing.domain.model.EntitlementAuditEntry;

/** Puerto de la bitácora de cambios de plan ({@code billing.entitlement_audit}); solo se agrega, nunca se edita. */
public interface EntitlementAuditPort {

    void record(EntitlementAuditEntry entry);
}
