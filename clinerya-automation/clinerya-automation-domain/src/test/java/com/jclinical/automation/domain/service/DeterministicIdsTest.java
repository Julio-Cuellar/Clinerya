package com.jclinical.automation.domain.service;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** UUIDv5 (RFC 4122) para ids de evento deterministas. */
class DeterministicIdsTest {

    private static final UUID NAMESPACE_DNS = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");

    @Test
    void matchesTheRfcVector() {
        assertEquals(UUID.fromString("886313e1-3b8a-5372-9b90-0c9aee199e5d"),
                DeterministicIds.uuidV5(NAMESPACE_DNS, "python.org"));
    }

    @Test
    void sameInputSameIdDifferentNameDifferentId() {
        UUID namespace = UUID.randomUUID();

        assertEquals(DeterministicIds.uuidV5(namespace, "a"), DeterministicIds.uuidV5(namespace, "a"));
        assertNotEquals(DeterministicIds.uuidV5(namespace, "a"), DeterministicIds.uuidV5(namespace, "b"));
    }
}
