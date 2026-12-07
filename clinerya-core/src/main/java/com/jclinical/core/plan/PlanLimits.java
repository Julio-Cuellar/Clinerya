package com.jclinical.core.plan;

/**
 * Límites incluidos en un plan. {@code null} significa sin tope.
 *
 * @param includedUsers colaboradores incluidos además del propietario
 * @param maxRooms consultorios máximos
 * @param includedStorageBytes almacenamiento incluido en bytes
 */
public record PlanLimits(Integer includedUsers, Integer maxRooms, Long includedStorageBytes) {

    public boolean unlimitedRooms() {
        return maxRooms == null;
    }

    public boolean unlimitedStorage() {
        return includedStorageBytes == null;
    }
}
