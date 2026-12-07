package com.jclinical.billing.infra.adapters.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jclinical.billing.domain.stripe.SubscriptionRecord;
import com.jclinical.core.plan.ClinicPlanCode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class StripeJdbcAdaptersTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    @Test
    void inboxReportsNewEventsOnlyWhenTheInsertWasNotSwallowedByTheConflict() {
        JdbcStripeEventInbox inbox = new JdbcStripeEventInbox(jdbc);
        when(jdbc.update(contains("ON CONFLICT (event_id) DO NOTHING"), any(Object[].class))).thenReturn(1, 0);

        assertTrue(inbox.registerIfNew("evt_1", "invoice.paid", Instant.now(), "{}"));
        assertFalse(inbox.registerIfNew("evt_1", "invoice.paid", Instant.now(), "{}"));
    }

    @Test
    void appliedInvoicesAreMarkedOnceUsingInsertOnConflict() {
        JdbcAppliedInvoiceRepository repository = new JdbcAppliedInvoiceRepository(jdbc);
        when(jdbc.update(contains("ON CONFLICT (invoice_id) DO NOTHING"), any(Object[].class))).thenReturn(1, 0);

        assertTrue(repository.markApplied("in_1"));
        assertFalse(repository.markApplied("in_1"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void subscriptionsAreFoundBySubscriptionAndByClinic() {
        JdbcSubscriptionRepository repository = new JdbcSubscriptionRepository(jdbc);
        UUID clinicId = UUID.randomUUID();
        SubscriptionRecord record = new SubscriptionRecord("sub_1", clinicId, "cus_1", ClinicPlanCode.PRO, 2, 0L,
                Instant.EPOCH, null);
        when(jdbc.query(contains("where subscription_id"), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of(record));
        when(jdbc.query(contains("where clinic_id"), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of());

        assertEquals(record, repository.findBySubscriptionId("sub_1").orElseThrow());
        assertTrue(repository.findByClinicId(clinicId).isEmpty());
    }

    @Test
    void savingASubscriptionUpsertsByItsId() {
        JdbcSubscriptionRepository repository = new JdbcSubscriptionRepository(jdbc);

        repository.save(new SubscriptionRecord("sub_1", UUID.randomUUID(), "cus_1", ClinicPlanCode.MAX, 0, 0L, null, null));

        verify(jdbc).update(contains("ON CONFLICT (subscription_id) DO UPDATE"), any(Object[].class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void expiredGraceIsQueriedByDeadline() {
        JdbcSubscriptionRepository repository = new JdbcSubscriptionRepository(jdbc);
        SubscriptionRecord record = new SubscriptionRecord("sub_1", UUID.randomUUID(), "cus_1", ClinicPlanCode.PRO, 0,
                0L, Instant.EPOCH, Instant.EPOCH);
        when(jdbc.query(contains("grace_until <= ?"), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of(record));

        assertEquals(List.of(record), repository.findGraceExpiredBy(Instant.now()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void allSubscriptionsAreListedOldestFirst() {
        JdbcSubscriptionRepository repository = new JdbcSubscriptionRepository(jdbc);
        SubscriptionRecord record = new SubscriptionRecord("sub_1", UUID.randomUUID(), "cus_1", ClinicPlanCode.PRO, 0,
                0L, null, null);
        when(jdbc.query(contains("order by updated_at"), any(RowMapper.class))).thenReturn(List.of(record));

        assertEquals(List.of(record), repository.findAll());
    }
}
