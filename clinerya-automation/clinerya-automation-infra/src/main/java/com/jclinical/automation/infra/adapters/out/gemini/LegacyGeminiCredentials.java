package com.jclinical.automation.infra.adapters.out.gemini;

import com.jclinical.automation.domain.agent.AgentCredentials;
import com.jclinical.automation.domain.agent.AgentCredentialsPort;
import com.jclinical.automation.domain.agent.AgentProvider;
import com.jclinical.automation.domain.model.ChannelSettings;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Puente temporal: entrega como credenciales de Gemini las columnas {@code gemini_*} de la configuracion del canal.
 * El frente de ajustes lo reemplaza por la lectura de {@code clinic_agent_credentials} y lo borra.
 */
public class LegacyGeminiCredentials implements AgentCredentialsPort {

    private final Function<UUID, Optional<ChannelSettings>> settings;

    public LegacyGeminiCredentials(Function<UUID, Optional<ChannelSettings>> settings) {
        this.settings = settings;
    }

    @Override
    public Optional<AgentCredentials> findActive(UUID clinicId) {
        return find(clinicId, AgentProvider.GEMINI);
    }

    @Override
    public Optional<AgentCredentials> find(UUID clinicId, AgentProvider provider) {
        if (provider != AgentProvider.GEMINI) {
            return Optional.empty();
        }
        return settings.apply(clinicId)
                .filter(found -> found.geminiApiKey() != null && !found.geminiApiKey().isBlank())
                .map(found -> new AgentCredentials(clinicId, AgentProvider.GEMINI, found.geminiApiKey(), found.geminiModel()));
    }
}
