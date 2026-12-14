package com.jclinical.automation.domain.ports.out;

import com.jclinical.automation.domain.agent.AgentProvider;

/** Prueba real de las credenciales contra Meta y los agentes de IA. El detalle nunca incluye el secreto. */
public interface ChannelConnectionCheckPort {

    CheckResult checkWhatsApp(String phoneNumberId, String accessToken);

    CheckResult checkGemini(String apiKey, String model);

    /** Consulta de solo lectura al agente. Un adaptador que no conoce al proveedor responde «no disponible», sin lanzar. */
    default CheckResult checkAgent(AgentProvider provider, String apiKey, String model) {
        if (provider == AgentProvider.GEMINI) {
            return checkGemini(apiKey, model);
        }
        return new CheckResult(false, "Este agente todavía no está disponible.");
    }

    record CheckResult(boolean ok, String detail) {}
}
