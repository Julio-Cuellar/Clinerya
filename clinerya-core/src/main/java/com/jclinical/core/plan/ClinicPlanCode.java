package com.jclinical.core.plan;

import java.util.Locale;

/** Planes comerciales de Clinerya, de menor a mayor. */
public enum ClinicPlanCode {
    PLUS,
    PRO,
    MAX;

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
