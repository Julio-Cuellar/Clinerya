package com.jclinical.payments.domain.policy;

import java.time.Duration;

/** La vigencia del QR de la política excede la vigencia máxima que admite Pey. */
public class QrTtlOutOfRangeException extends IllegalArgumentException {

    private final transient Duration requested;
    private final transient Duration max;

    public QrTtlOutOfRangeException(Duration requested, Duration max) {
        super("La vigencia del QR (" + requested.toSeconds() + " s) excede el máximo de Pey ("
                + max.toSeconds() + " s)");
        this.requested = requested;
        this.max = max;
    }

    public Duration requested() {
        return requested;
    }

    public Duration max() {
        return max;
    }
}
