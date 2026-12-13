package com.jclinical.payments.domain.review;

import java.util.UUID;

/** Resultado de {@link ReviewCaseService#onBookingFailed}: si el caso se creó ahora y si el intent pasó a revisión. */
public record BookingFailureOutcome(UUID caseId, boolean created, boolean movedToReview) {
}
