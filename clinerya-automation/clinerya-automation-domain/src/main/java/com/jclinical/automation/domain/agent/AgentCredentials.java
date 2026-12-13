package com.jclinical.automation.domain.agent;

import java.util.UUID;

/** Clave y modelo de un agente de una clinica. La clave viaja en claro solo dentro del proceso y no se imprime. */
public record AgentCredentials(UUID clinicId, AgentProvider provider, String apiKey, String model) {

    @Override
    public String toString() {
        return "AgentCredentials[clinicId=" + clinicId + ", provider=" + provider + ", model=" + model + ", apiKey=***]";
    }
}
