package com.jclinical.automation.infra.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.automation.domain.agent.AgentCredentialsPort;
import com.jclinical.automation.domain.agent.ConversationModelPort;
import com.jclinical.automation.domain.ports.out.ChannelSettingsRepositoryPort;
import com.jclinical.automation.infra.adapters.out.deepseek.DeepSeekConversationModel;
import com.jclinical.automation.infra.adapters.out.deepseek.RoutingConversationModel;
import com.jclinical.automation.infra.adapters.out.gemini.GeminiConversationModel;
import com.jclinical.automation.infra.adapters.out.gemini.LegacyGeminiCredentials;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/** Proveedores disponibles para el agente; las credenciales por clínica las administra el frente de ajustes. */
@Configuration
public class AgentProvidersConfig {
    @Bean
    @ConditionalOnMissingBean(AgentCredentialsPort.class)
    public AgentCredentialsPort legacyAgentCredentials(ChannelSettingsRepositoryPort settings) {
        return new LegacyGeminiCredentials(settings::findByClinicId);
    }

    @Bean
    public ConversationModelPort geminiConversationModel(ObjectMapper mapper, AgentCredentialsPort credentials,
            @Value("${app.automation.gemini.base-url:${GEMINI_BASE_URL:https://generativelanguage.googleapis.com}}") String baseUrl) {
        return new GeminiConversationModel(agentRestClient(), mapper, baseUrl, credentials);
    }

    @Bean
    public DeepSeekConversationModel deepSeekConversationModel(ObjectMapper mapper, AgentCredentialsPort credentials,
            @Value("${app.automation.deepseek.base-url:${DEEPSEEK_BASE_URL:https://api.deepseek.com}}") String baseUrl) {
        return new DeepSeekConversationModel(agentRestClient(), mapper, baseUrl, credentials);
    }

    @Bean
    public ConversationModelPort routingConversationModel(AgentCredentialsPort credentials,
                                                           @Qualifier("geminiConversationModel") ConversationModelPort geminiConversationModel,
                                                           DeepSeekConversationModel deepSeekConversationModel) {
        return new RoutingConversationModel(credentials, geminiConversationModel, deepSeekConversationModel);
    }

    private static RestClient agentRestClient() {
        org.springframework.http.client.SimpleClientHttpRequestFactory factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(20));
        return RestClient.builder().requestFactory(factory).build();
    }
}
