package com.jclinical.automation.domain.agent;

import java.util.List;
import java.util.Optional;

/** Catalogo de agentes y modelos. Sale de la configuracion (los proveedores retiran modelos), no de constantes. */
public interface AgentCatalogPort {

    /** Siempre en el orden de {@link AgentProvider#values()}. */
    List<AgentDescriptor> agents();

    Optional<AgentDescriptor> find(AgentProvider provider);

    default boolean accepts(AgentProvider provider, String model) {
        return find(provider).map(agent -> agent.accepts(model)).orElse(false);
    }
}
