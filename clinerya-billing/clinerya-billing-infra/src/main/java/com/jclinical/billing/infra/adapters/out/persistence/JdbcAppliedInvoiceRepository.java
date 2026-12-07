package com.jclinical.billing.infra.adapters.out.persistence;

import com.jclinical.billing.domain.stripe.AppliedInvoicePort;
import org.springframework.jdbc.core.JdbcTemplate;

public class JdbcAppliedInvoiceRepository implements AppliedInvoicePort {

    private final JdbcTemplate jdbc;

    public JdbcAppliedInvoiceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean markApplied(String invoiceId) {
        return jdbc.update(
                "INSERT INTO billing.stripe_applied_invoices (invoice_id) VALUES (?) ON CONFLICT (invoice_id) DO NOTHING",
                invoiceId) == 1;
    }
}
