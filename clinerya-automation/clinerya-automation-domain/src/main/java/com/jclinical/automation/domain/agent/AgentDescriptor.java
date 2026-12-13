package com.jclinical.automation.domain.agent;

import java.util.List;

/** Un agente del catalogo con su lista de modelos propia (nunca compartida con otro agente) y su modelo por defecto. */
public record AgentDescriptor(AgentProvider provider, String defaultModel, List<AgentModelOption> models,
                              boolean requiresDataNotice) {

    public AgentDescriptor {
        models = models == null ? List.of() : List.copyOf(models);
        if (models.isEmpty() || models.stream().noneMatch(model -> model.id().equals(defaultModel))) {
            throw new IllegalArgumentException("El modelo por defecto debe estar en la lista del agente.");
        }
    }

    public AgentDescriptor(AgentProvider provider, String defaultModel, List<AgentModelOption> models) {
        this(provider, defaultModel, models, false);
    }

    public boolean accepts(String model) {
        return model != null && models.stream().anyMatch(option -> option.id().equals(model));
    }
}
