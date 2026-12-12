package com.jclinical.payments.domain.agenda;

import java.util.UUID;

/**
 * Puerto de salida de solo lectura de Payments hacia Agenda (D-4, regla 1.5). Nunca escribe en
 * Agenda ni toma sus bloqueos. El adaptador vive fuera de este módulo (lo aporta la integración) y
 * convierte la hora civil del hold a instante UTC (I11).
 */
public interface HoldReadPort {

    /**
     * @param holdId id del hold; puede ser {@code null} (intent sin hold)
     * @return el hold, o {@link HoldStatus#MISSING} si {@code holdId} es nulo o no existe, o
     *         {@link HoldStatus#UNKNOWN} si Agenda no responde; nunca {@code null}
     */
    HoldView find(UUID holdId);
}
