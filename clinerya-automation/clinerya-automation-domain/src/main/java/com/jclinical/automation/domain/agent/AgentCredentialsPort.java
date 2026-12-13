package com.jclinical.automation.domain.agent;

import java.util.Optional;
import java.util.UUID;

/** Lee las credenciales de agentes de una clinica. Lo implementa el frente de ajustes; lo consumen los adaptadores. */
public interface AgentCredentialsPort {

    /** Las del agente activo de la clinica; vacio si no hay agente activo o le falta la clave. */
    Optional<AgentCredentials> findActive(UUID clinicId);

    /** Las de un agente concreto (haya o no sea el activo); vacio si no tiene clave. */
    Optional<AgentCredentials> find(UUID clinicId, AgentProvider provider);

    /** Guarda la clave y el modelo para una clínica y proveedor. */
    default void save(AgentCredentials credentials, java.time.LocalDateTime verifiedAt,
                      java.time.LocalDateTime noticeAcceptedAt, UUID updatedBy, java.time.LocalDateTime updatedAt) {
        throw new UnsupportedOperationException("Este adaptador es de solo lectura.");
    }

    /** Elimina las credenciales del proveedor para la clínica. */
    default void delete(UUID clinicId, AgentProvider provider) {
        throw new UnsupportedOperationException("Este adaptador es de solo lectura.");
    }

    default java.time.LocalDateTime verifiedAt(UUID clinicId, AgentProvider provider) { return null; }

    default java.time.LocalDateTime noticeAcceptedAt(UUID clinicId, AgentProvider provider) { return null; }
}
