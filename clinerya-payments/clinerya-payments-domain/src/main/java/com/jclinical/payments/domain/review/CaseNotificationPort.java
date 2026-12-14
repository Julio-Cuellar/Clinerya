package com.jclinical.payments.domain.review;

import java.util.UUID;

/**
 * Aviso in-app a los administradores de la clínica cuando se abre un caso. B12 lo implementa. Se
 * invoca <b>dentro de la transacción</b> que abre el caso: la implementación debe escribir en una
 * cola o tabla de notificaciones (nunca enviar nada externo ni registrar datos personales). Solo lleva
 * ids y el tipo del caso. Se llama una vez por caso nuevo, nunca en un replay.
 */
public interface CaseNotificationPort {

    void caseOpened(UUID clinicId, UUID caseId, ReviewCaseType type);

    /** No notifica: para ensamblados sin notificaciones y pruebas. */
    CaseNotificationPort NONE = (clinicId, caseId, type) -> { };
}
