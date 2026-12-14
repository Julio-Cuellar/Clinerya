package com.jclinical.payments.domain.issuance.async;

import java.time.Instant;
import java.util.Objects;

/**
 * Trabajo reclamado por un worker: el snapshot mas el token de <b>fencing</b> ({@code leaseOwner} +
 * {@code leaseGeneration}). Todo heartbeat, transicion de job/intent y la barrera deben presentar ese token.
 */
public record LeasedJob(IssuanceJob job, String leaseOwner, long leaseGeneration, Instant leaseUntil) {
    public LeasedJob {
        Objects.requireNonNull(job, "job");
        Objects.requireNonNull(leaseOwner, "leaseOwner");
        Objects.requireNonNull(leaseUntil, "leaseUntil");
    }
}
