package com.jclinical.automation.domain.agent;

/** Un modelo de la lista de un agente: {@code id} es el que se envia al proveedor y {@code displayName} lo que ve la persona. */
public record AgentModelOption(String id, String displayName) {

    public AgentModelOption {
        if (id == null || id.isBlank() || displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("El modelo necesita identificador y nombre.");
        }
    }
}
