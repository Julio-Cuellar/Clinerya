package com.jclinical.payments.infra.issuance;

import com.jclinical.payments.domain.issuance.async.IssuanceMetricsPort;
import io.micrometer.core.instrument.MeterRegistry;

import java.time.Duration;
import java.util.Objects;

/** Métricas H3 sin identificadores de clínica, intent, paciente ni contenido QR. */
public final class MicrometerIssuanceMetrics implements IssuanceMetricsPort {
    private static final String PROVIDER = "pey";
    private static final String CHANNEL = "QR";
    private final MeterRegistry registry;

    public MicrometerIssuanceMetrics(MeterRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    @Override public void accepted() { count("accepted", "ACCEPTED"); }

    @Override public void capacityRejected(String scope) {
        count("capacity.rejected", "CAPACITY_REJECTED");
    }

    @Override public void chargeCall(Duration elapsed, String outcome) {
        Objects.requireNonNull(elapsed, "elapsed");
        if (elapsed.isNegative()) throw new IllegalArgumentException("elapsed debe ser >= 0");
        registry.timer("payments.codi.issuance.charge", "provider", PROVIDER,
                "outcome", safeOutcome(outcome), "channel", CHANNEL).record(elapsed);
    }

    @Override public void leasesRecovered(int count) {
        if (count > 0) registry.counter("payments.codi.issuance.leases.recovered", "provider", PROVIDER,
                "outcome", "RECOVERED", "channel", CHANNEL).increment(count);
    }

    @Override public void unknown() { count("unknown", "UNKNOWN"); }

    @Override public void lateReceipt(String result) { count("late.receipt", safeOutcome(result)); }

    @Override public void deliverySuppressed(String reason) { count("delivery.suppressed", "SUPPRESSED"); }

    private void count(String suffix, String outcome) {
        registry.counter("payments.codi.issuance." + suffix, "provider", PROVIDER,
                "outcome", safeOutcome(outcome), "channel", CHANNEL).increment();
    }

    private static String safeOutcome(String value) {
        if (value == null) return "OTHER";
        return switch (value) {
            case "ACCEPTED", "REJECTED", "UNKNOWN", "RECOVERED", "SUPPRESSED", "CAPACITY_REJECTED",
                    "ISSUED", "REVIEW", "NOOP", "CONFLICT" -> value;
            default -> "OTHER";
        };
    }
}
