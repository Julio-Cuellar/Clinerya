package com.jclinical.automation.infra.adapters.out.deepseek;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.automation.domain.agent.AgentCredentialsPort;
import com.jclinical.automation.domain.agent.AgentProvider;
import com.jclinical.automation.infra.adapters.out.chatcompletions.ChatCompletionsConversationModel;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/** Adaptador Chat Completions de DeepSeek; conserva thinking desactivado y los reintentos existentes. */
public class DeepSeekConversationModel extends ChatCompletionsConversationModel {
    public static final String BUBBLE_SEPARATOR = ChatCompletionsConversationModel.BUBBLE_SEPARATOR;

    public DeepSeekConversationModel(RestClient client, ObjectMapper mapper, String baseUrl, AgentCredentialsPort credentials) {
        this(client, mapper, baseUrl, credentials, Duration.ofSeconds(1));
    }

    public DeepSeekConversationModel(RestClient client, ObjectMapper mapper, String baseUrl, AgentCredentialsPort credentials, Duration retryDelay) {
        super(client, mapper, baseUrl, credentials, AgentProvider.DEEPSEEK, "DeepSeek", true, null, retryDelay);
    }
}
