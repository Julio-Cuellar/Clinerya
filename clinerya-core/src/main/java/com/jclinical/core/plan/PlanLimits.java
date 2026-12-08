package com.jclinical.core.plan;

/**
 * Límites incluidos en un plan. {@code null} significa sin tope.
 *
 * @param includedUsers colaboradores incluidos además del propietario
 * @param maxRooms consultorios máximos
 * @param includedStorageBytes almacenamiento incluido en bytes
 */
public record PlanLimits(Integer includedUsers, Integer maxRooms, Long includedStorageBytes) {

    /** Verdadero si el plan no limita los consultorios. */
    public boolean unlimitedRooms() {
        return maxRooms == null;
    }

    /** Verdadero si el plan no limita el almacenamiento. */
    public boolean unlimitedStorage() {
        return includedStorageBytes == null;
    }
}
