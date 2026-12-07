package com.jclinical.billing.infra.adapters.out.stripe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jclinical.billing.domain.stripe.RemoteStatus;
import com.jclinical.billing.domain.stripe.RemoteSubscription;
import com.jclinical.core.plan.ClinicPlanCode;
import com.stripe.model.Subscription;
import com.stripe.net.ApiResource;
import org.junit.jupiter.api.Test;

class RemoteSubscriptionMapperTest {

    private static RemoteSubscription map(String json) {
        return RemoteSubscriptionMapper.from(ApiResource.GSON.fromJson(json, Subscription.class));
    }

    @Test
    void anActiveSubscriptionWithAPaidInvoiceCarriesItsPlanMetadata() {
        RemoteSubscription remote = map("""
                {"id":"sub_1","status":"active",
                 "latest_invoice":{"id":"in_1","status":"paid","amount_paid":59900,"currency":"mxn"},
                 "metadata":{"planCode":"PRO","extraUsers":"3","extraStorageBytes":"1024"}}
                """);

        assertEquals("sub_1", remote.subscriptionId());
        assertEquals(RemoteStatus.HEALTHY, remote.status());
        assertEquals("in_1", remote.latestInvoiceId());
        assertTrue(remote.latestInvoicePaid());
        assertEquals(ClinicPlanCode.PRO, remote.planCode());
        assertEquals(3, remote.extraUsers());
        assertEquals(1024L, remote.extraStorageBytes());
        assertEquals(59900L, remote.amountPaidCents());
        assertEquals("mxn", remote.currency());
    }

    @Test
    void trialingCountsAsHealthyAndAnOpenInvoiceIsNotPaid() {
        RemoteSubscription remote = map("""
                {"id":"sub_1","status":"trialing","latest_invoice":{"id":"in_2","status":"open"}}
                """);

        assertEquals(RemoteStatus.HEALTHY, remote.status());
        assertFalse(remote.latestInvoicePaid());
        assertNull(remote.planCode());
        assertEquals(0, remote.extraUsers());
    }

    @Test
    void statusesAreGroupedByTheirEffectOnAccess() {
        assertEquals(RemoteStatus.PAST_DUE, map("{\"id\":\"s\",\"status\":\"past_due\"}").status());
        assertEquals(RemoteStatus.PAST_DUE, map("{\"id\":\"s\",\"status\":\"unpaid\"}").status());
        assertEquals(RemoteStatus.CANCELED, map("{\"id\":\"s\",\"status\":\"canceled\"}").status());
        assertEquals(RemoteStatus.CANCELED, map("{\"id\":\"s\",\"status\":\"incomplete_expired\"}").status());
        assertEquals(RemoteStatus.OTHER, map("{\"id\":\"s\",\"status\":\"incomplete\"}").status());
        assertEquals(RemoteStatus.OTHER, map("{\"id\":\"s\",\"status\":\"paused\"}").status());
    }

    @Test
    void aSubscriptionWithoutInvoiceOrMetadataStillMaps() {
        RemoteSubscription remote = map("{\"id\":\"s\",\"status\":\"active\"}");

        assertNull(remote.latestInvoiceId());
        assertFalse(remote.latestInvoicePaid());
        assertNull(remote.planCode());
    }

    @Test
    void invalidNumericMetadataFallsBackToZero() {
        RemoteSubscription remote = map("""
                {"id":"s","status":"active","metadata":{"planCode":"INEXISTENTE","extraUsers":"x","extraStorageBytes":"-5"}}
                """);

        assertNull(remote.planCode());
        assertEquals(0, remote.extraUsers());
        assertEquals(0L, remote.extraStorageBytes());
    }
}
