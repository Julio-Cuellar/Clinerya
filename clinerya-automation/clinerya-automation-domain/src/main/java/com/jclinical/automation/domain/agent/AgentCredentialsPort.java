package com.jclinical.automation.domain.agent;

import java.util.Optional;
import java.util.UUID;

/** Lee las credenciales de agentes de una clinica. Lo implementa el frente de ajustes; lo consumen los adaptadores. */
public interface AgentCredentialsPort {

    /** Las del agente activo de la clinica; vacio si no hay agente activo o le falta la clave. */
    Optional<AgentCredentials> findActive(UUID clinicId);

    /** Las de un agente concreto (haya o no sea el activo); vacio si no tiene clave. */
    Optional<AgentCredentials> find(UUID clinicId, AgentProvider provider);
}
