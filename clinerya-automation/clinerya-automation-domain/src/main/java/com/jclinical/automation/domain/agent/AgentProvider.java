package com.jclinical.automation.domain.agent;

/** Agentes de IA que una clinica puede elegir. {@link #displayName()} es el texto de la lista «Seleccionar agente». */
public enum AgentProvider {
    GEMINI("Gemini"),
    DEEPSEEK("DeepSeek"),
    OPENROUTER("OpenRouter");

    private final String displayName;

    AgentProvider(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }

    /** Nombre exacto del enum (el del JSON de la API); cualquier otro valor, incluso con espacios, se rechaza. */
    public static AgentProvider parse(String value) {
        if (value != null) {
            for (AgentProvider provider : values()) {
                if (provider.name().equals(value)) {
                    return provider;
                }
            }
        }
        throw new IllegalArgumentException("El agente de IA no es válido.");
    }
}
