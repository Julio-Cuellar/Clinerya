package com.jclinical.cash.domain.ports.out;

import java.util.Optional;
import java.util.UUID;

/** Looks up the patient associated with a Payments intent without exposing Payments tables. */
public interface PeyTicketPatientLookupPort {
    /** Returns the patient id for the given intent and clinic; neither id is logged or emitted. */
    Optional<UUID> findPatientIdByIntentId(UUID intentId, UUID clinicId);
}
