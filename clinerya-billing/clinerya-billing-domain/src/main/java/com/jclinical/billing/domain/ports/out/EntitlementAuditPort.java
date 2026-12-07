package com.jclinical.billing.domain.ports.out;

import com.jclinical.billing.domain.model.EntitlementAuditEntry;

public interface EntitlementAuditPort {

    void record(EntitlementAuditEntry entry);
}
