package com.jclinical.auth.domain.service;

import java.time.Clock;
import java.time.Duration;

/** Esqueleto de la fase ROJO: todavía no limita nada. */
final class LoginAttemptLimiter {

    LoginAttemptLimiter(Clock clock, int maxFailures, Duration window, int maxTrackedKeys) {
    }

    boolean isBlocked(String email) {
        return false;
    }

    void recordFailure(String email) {
    }

    void reset(String email) {
    }

    int trackedKeys() {
        return 0;
    }
}
