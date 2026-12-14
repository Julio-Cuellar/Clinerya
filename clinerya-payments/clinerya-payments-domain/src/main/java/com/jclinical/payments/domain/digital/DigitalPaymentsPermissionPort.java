package com.jclinical.payments.domain.digital;

import java.util.UUID;

/** Permisos de «Pagos digitales». Lo implementa {@code clinerya-app} con {@code VIEW_ACCOUNTING} / {@code MANAGE_ACCOUNTING}. */
public interface DigitalPaymentsPermissionPort {

    /** Puede ver la lista, el resumen y el detalle de los pagos digitales de la clínica. */
    boolean canView(UUID userId, UUID clinicId);

    /** Puede ejecutar acciones (reenviar, reemitir, resolver casos). Reservado para fases posteriores. */
    boolean canManage(UUID userId, UUID clinicId);
}
