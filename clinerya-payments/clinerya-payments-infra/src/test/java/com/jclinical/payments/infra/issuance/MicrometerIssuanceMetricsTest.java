package com.jclinical.payments.infra.issuance;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MicrometerIssuanceMetricsTest {
    @Test
    void measurementsUseOnlyLowCardinalityApprovedTags() {
        var registry = new SimpleMeterRegistry();
        var metrics = new MicrometerIssuanceMetrics(registry);
        metrics.accepted();
        metrics.capacityRejected("CLINIC");
        metrics.chargeCall(Duration.ofMillis(4), "UNKNOWN");
        metrics.leasesRecovered(2);
        metrics.unknown();
        metrics.lateReceipt("CONFLICT");
        metrics.deliverySuppressed("patient-specific-reason");

        registry.getMeters().forEach(meter -> assertEquals(Set.of("channel", "outcome", "provider"),
                meter.getId().getTags().stream().map(tag -> tag.getKey()).collect(java.util.stream.Collectors.toSet())));
        assertEquals(1.0, registry.get("payments.codi.issuance.accepted").counter().count());
        assertEquals("SUPPRESSED", registry.get("payments.codi.issuance.delivery.suppressed").counter().getId()
                .getTag("outcome"));
    }
}
