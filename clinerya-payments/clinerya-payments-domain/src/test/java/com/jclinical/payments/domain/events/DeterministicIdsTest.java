package com.jclinical.payments.domain.events;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DeterministicIdsTest {

    private static final UUID INTENT = UUID.fromString("7f3c9d10-2222-4444-8888-1234567890cd");

    @Test
    void matchesTheUuidV5VectorOfTheAntifraudContract() {
        UUID contractNamespace = UUID.fromString("7c9e6679-7425-40de-944b-e07fc1f90ae7");

        assertEquals(UUID.fromString("2dde88c7-7550-5d7e-9377-32e73e066256"),
                DeterministicIds.uuidV5(contractNamespace, "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d"));
    }

    @Test
    void sameFactSameIdDifferentFactDifferentId() {
        assertEquals(DeterministicIds.requestedEventId(INTENT, "tx_1"), DeterministicIds.requestedEventId(INTENT, "tx_1"));
        assertNotEquals(DeterministicIds.requestedEventId(INTENT, "tx_1"), DeterministicIds.requestedEventId(INTENT, "tx_2"));
        assertEquals(DeterministicIds.confirmedEventId(INTENT), DeterministicIds.confirmedEventId(INTENT));
        assertNotEquals(DeterministicIds.confirmedEventId(INTENT), DeterministicIds.confirmedEventId(UUID.randomUUID()));
        assertNotEquals(DeterministicIds.suspendedEventId(INTENT, "FRAUD_REVIEW"),
                DeterministicIds.suspendedEventId(INTENT, "FRAUD_BLOCK"));
        assertNotEquals(DeterministicIds.confirmedEventId(INTENT), DeterministicIds.suspendedEventId(INTENT, "x"));
    }

    @Test
    void idsAreRfc4122Version5() {
        UUID id = DeterministicIds.confirmedEventId(INTENT);

        assertEquals(5, id.version());
        assertEquals(2, id.variant());
    }

    @Test
    void nullsAreRejected() {
        assertThrows(NullPointerException.class, () -> DeterministicIds.requestedEventId(INTENT, null));
        assertThrows(NullPointerException.class, () -> DeterministicIds.suspendedEventId(INTENT, null));
    }
}
