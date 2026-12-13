package com.jclinical.automation.infra.adapters.out.openrouter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.automation.domain.agent.AgentCredentialsPort;
import com.jclinical.automation.domain.agent.AgentProvider;
import com.jclinical.automation.infra.adapters.out.chatcompletions.ChatCompletionsConversationModel;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/** Adaptador OpenRouter Chat Completions con atribución Clinerya y sin parámetro propietario de DeepSeek. */
public class OpenRouterConversationModel extends ChatCompletionsConversationModel {
    public OpenRouterConversationModel(RestClient client, ObjectMapper mapper, String baseUrl, AgentCredentialsPort credentials) {
        this(client, mapper, baseUrl, credentials, Duration.ofSeconds(1));
    }

    public OpenRouterConversationModel(RestClient client, ObjectMapper mapper, String baseUrl,
                                      AgentCredentialsPort credentials, Duration retryDelay) {
        super(client, mapper, baseUrl, credentials, AgentProvider.OPENROUTER, "OpenRouter", false, "Clinerya", retryDelay);
    }
}
