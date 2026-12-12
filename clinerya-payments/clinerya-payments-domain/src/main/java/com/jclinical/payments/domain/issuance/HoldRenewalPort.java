package com.jclinical.payments.domain.issuance;

import java.time.Instant;
import java.util.UUID;

/**
 * Puerto de salida de Payments hacia Agenda: renueva el hold de la solicitud antes de emitir a Pey (D-2, I12). La
 * llamada es una transaccion corta de Agenda y se hace SIN transaccion de Payments (§6.1).
 */
public interface HoldRenewalPort {

    /**
     * Renueva el hold hasta {@code requestedExpiresAt} (UTC). Agenda lo hace por compare-and-set desde
     * {@code ACTIVE} bajo el bloqueo del medico, fija {@code max(actual, solicitado)} y rechaza un hold con
     * {@code expires_at <= ahora} (I12/E13).
     *
     * @return {@link HoldRenewal.Renewed} con la vigencia resultante, o {@link HoldRenewal.Rejected} si Agenda lo
     *         niega por una razon de negocio (vencido, liberado, horario ocupado)
     * @throws RuntimeException ante un error tecnico (el resultado es desconocido, pero aun no se llamo a Pey)
     */
    HoldRenewal renew(UUID clinicId, UUID holdId, Instant requestedExpiresAt);

    /** Resultado de la renovacion. */
    sealed interface HoldRenewal permits HoldRenewal.Renewed, HoldRenewal.Rejected {
        /** @param expiresAt vigencia del hold tras renovar (instante UTC, zona de Agenda convertida con I11) */
        record Renewed(Instant expiresAt) implements HoldRenewal { }

        /** @param detail causa de negocio sin datos personales (solo para diagnostico) */
        record Rejected(String detail) implements HoldRenewal { }
    }
}
