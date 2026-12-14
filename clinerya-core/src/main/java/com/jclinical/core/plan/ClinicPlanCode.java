package com.jclinical.core.plan;

import java.util.Locale;

/** Planes comerciales de Clinerya, de menor a mayor. */
public enum ClinicPlanCode {
    PLUS,
    PRO,
    MAX;

    /**
     * Convierte el texto de una petición en un plan, sin distinguir mayúsculas ni espacios en los extremos.
     *
     * @throws IllegalArgumentException si falta o no corresponde a ningún plan
     */
    public static ClinicPlanCode fromText(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("El plan es obligatorio.");
        }
        try {
            return valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Plan desconocido: " + text.trim(), ex);
        }
    }
}
