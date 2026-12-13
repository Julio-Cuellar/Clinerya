package com.jclinical.automation.infra.adapters.out.deepseek;

import com.jclinical.automation.domain.agent.AgentCredentials;
import com.jclinical.automation.domain.agent.AgentCredentialsPort;
import com.jclinical.automation.domain.agent.AgentProvider;
import com.jclinical.automation.domain.agent.ConversationModelPort;
import com.jclinical.automation.domain.agent.ModelStep;
import com.jclinical.automation.domain.agent.ToolSpec;
import java.util.List;
import java.util.UUID;

/** Selecciona el modelo de la clínica según el proveedor activo guardado en ajustes. */
public class RoutingConversationModel implements ConversationModelPort {
    private final AgentCredentialsPort credentials;
    private final ConversationModelPort gemini;
    private final ConversationModelPort deepseek;

    public RoutingConversationModel(AgentCredentialsPort credentials, ConversationModelPort gemini, ConversationModelPort deepseek) {
        this.credentials = credentials;
        this.gemini = gemini;
        this.deepseek = deepseek;
    }

    @Override
    public ModelStep next(UUID clinicId, String systemInstruction, List<com.jclinical.automation.domain.agent.AgentMessage> transcript,
                          List<ToolSpec> tools) {
        AgentCredentials active = credentials.findActive(clinicId)
                .orElseThrow(() -> new IllegalStateException("La clínica no tiene un agente de IA activo configurado."));
        if (active.provider() == AgentProvider.GEMINI) return gemini.next(clinicId, systemInstruction, transcript, tools);
        if (active.provider() == AgentProvider.DEEPSEEK) return deepseek.next(clinicId, systemInstruction, transcript, tools);
        throw new IllegalStateException("La clínica no tiene un agente de IA activo configurado.");
    }
}
