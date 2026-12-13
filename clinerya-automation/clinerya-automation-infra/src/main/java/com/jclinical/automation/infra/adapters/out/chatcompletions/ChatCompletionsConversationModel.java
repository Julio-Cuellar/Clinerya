package com.jclinical.automation.infra.adapters.out.chatcompletions;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jclinical.automation.domain.agent.AgentCredentials;
import com.jclinical.automation.domain.agent.AgentCredentialsPort;
import com.jclinical.automation.domain.agent.AgentMessage;
import com.jclinical.automation.domain.agent.AgentProvider;
import com.jclinical.automation.domain.agent.ConversationModelPort;
import com.jclinical.automation.domain.agent.ModelStep;
import com.jclinical.automation.domain.agent.ToolSpec;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Adaptador Chat Completions de DeepSeek; desactiva thinking para no almacenar razonamiento entre turnos. */
public abstract class ChatCompletionsConversationModel implements ConversationModelPort {
    public static final String BUBBLE_SEPARATOR = "---";
    private static final Duration DEFAULT_RETRY_DELAY = Duration.ofSeconds(1);
    private static final TypeReference<Map<String, Object>> ARGUMENTS = new TypeReference<>() {};
    private final AgentProvider provider;
    private final String providerName;
    private final boolean deepseekThinking;
    private final String title;
    private final RestClient restClient;
    private final ObjectMapper mapper;
    private final String baseUrl;
    private final AgentCredentialsPort credentials;
    private final Duration retryDelay;

    protected ChatCompletionsConversationModel(RestClient client, ObjectMapper mapper, String baseUrl,
            AgentCredentialsPort credentials, AgentProvider provider, String providerName, boolean deepseekThinking,
            String title) {
        this(client, mapper, baseUrl, credentials, provider, providerName, deepseekThinking, title, DEFAULT_RETRY_DELAY);
    }

    protected ChatCompletionsConversationModel(RestClient client, ObjectMapper mapper, String baseUrl,
            AgentCredentialsPort credentials, AgentProvider provider, String providerName, boolean deepseekThinking,
            String title, Duration retryDelay) {
        this.provider = provider;
        this.providerName = providerName;
        this.deepseekThinking = deepseekThinking;
        this.title = title;
        this.restClient = client;
        this.mapper = mapper;
        this.baseUrl = baseUrl;
        this.credentials = credentials;
        this.retryDelay = retryDelay;
    }

    @Override
    public ModelStep next(UUID clinicId, String systemInstruction, List<AgentMessage> transcript, List<ToolSpec> tools) {
        AgentCredentials clinic = credentials.find(clinicId, provider)
                .filter(found -> found.apiKey() != null && !found.apiKey().isBlank())
                .orElseThrow(() -> new IllegalStateException("La clínica no tiene configurada su clave de " + providerName));
        String body = json(request(clinic.model(), systemInstruction, transcript, tools));
        JsonNode response;
        try {
            response = post(clinic, body);
        } catch (RestClientResponseException rejected) {
            if (!retryable(rejected)) throw rejected(rejected);
            pause();
            try { response = post(clinic, body); }
            catch (RestClientResponseException repeated) { throw rejected(repeated); }
            catch (RestClientException unreachable) { throw unavailable(); }
        } catch (RestClientException unreachable) {
            throw unavailable();
        }
        return step(response);
    }

    private JsonNode post(AgentCredentials clinic, String body) {
        return restClient.post().uri(baseUrl + "/chat/completions")
                .header("Authorization", "Bearer " + clinic.apiKey())
                .headers(headers -> { if (title != null) headers.set("X-Title", title); })
                .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class);
    }

    private static boolean retryable(RestClientResponseException error) {
        return error.getStatusCode().value() == 429 || error.getStatusCode().is5xxServerError();
    }

    private IllegalStateException rejected(RestClientResponseException error) {
        return new IllegalStateException(providerName + " rechazó la solicitud (HTTP " + error.getStatusCode().value() + ").");
    }

    private IllegalStateException unavailable() {
        return new IllegalStateException("No se pudo conectar con " + providerName + ". Intenta de nuevo en unos minutos.");
    }

    private void pause() {
        if (retryDelay.isZero()) return;
        try { Thread.sleep(retryDelay.toMillis()); }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Se interrumpió la espera para reintentar con " + providerName + ".");
        }
    }

    private ObjectNode request(String model, String system, List<AgentMessage> transcript, List<ToolSpec> tools) {
        ObjectNode request = mapper.createObjectNode().put("model", model);
        ArrayNode messages = request.putArray("messages");
        messages.addObject().put("role", "system").put("content", system + "\n\nSi quieres mandar varios mensajes de WhatsApp seguidos, sepáralos con una línea que diga solo " + BUBBLE_SEPARATOR + ".");
        for (int i = 0; i < transcript.size(); i++) {
            AgentMessage message = transcript.get(i);
            switch (message) {
                case AgentMessage.User user -> messages.addObject().put("role", "user").put("content", user.text());
                case AgentMessage.Assistant assistant -> messages.addObject().put("role", "assistant").put("content", assistant.text());
                case AgentMessage.Note note -> messages.addObject().put("role", "user").put("content", "[Nota del sistema, el paciente no la ve] " + note.text());
                case AgentMessage.ToolCall ignored -> {
                    ObjectNode assistant = messages.addObject().put("role", "assistant").put("content", "");
                    ArrayNode calls = assistant.putArray("tool_calls");
                    while (i < transcript.size() && transcript.get(i) instanceof AgentMessage.ToolCall call) {
                        ObjectNode fn = calls.addObject().put("id", call.id()).put("type", "function").putObject("function");
                        fn.put("name", call.name()).put("arguments", json(call.arguments()));
                        i++;
                    }
                    i--;
                }
                case AgentMessage.ToolResult result -> messages.addObject().put("role", "tool")
                        .put("tool_call_id", result.callId()).put("content", json(result.content()));
            }
        }
        if (!tools.isEmpty()) {
            ArrayNode declarations = request.putArray("tools");
            tools.forEach(tool -> {
                ObjectNode fn = declarations.addObject().put("type", "function").putObject("function");
                fn.put("name", tool.name()).put("description", tool.description());
                ObjectNode params = fn.putObject("parameters").put("type", "object");
                ObjectNode properties = params.putObject("properties");
                ArrayNode required = params.putArray("required");
                tool.parameters().forEach(param -> {
                    properties.putObject(param.name()).put("type", param.type().toLowerCase(Locale.ROOT)).put("description", param.description());
                    if (param.required()) required.add(param.name());
                });
                if (required.isEmpty()) params.remove("required");
            });
            request.put("tool_choice", "auto");
        }
        if (deepseekThinking) request.putObject("thinking").put("type", "disabled");
        return request;
    }

    private ModelStep step(JsonNode response) {
        JsonNode message = response == null ? null : response.at("/choices/0/message");
        if (message == null || message.isMissingNode()) throw new IllegalStateException(providerName + " no devolvió contenido.");
        JsonNode toolCalls = message.path("tool_calls");
        if (toolCalls.isArray() && !toolCalls.isEmpty()) {
            List<AgentMessage.ToolCall> calls = new ArrayList<>();
            for (JsonNode toolCall : toolCalls) {
                JsonNode fn = toolCall.path("function");
                Map<String, Object> args;
                try { args = mapper.readValue(fn.path("arguments").asText("{}"), ARGUMENTS); }
                catch (JsonProcessingException invalid) { throw new IllegalStateException(providerName + " devolvió argumentos de herramienta no válidos."); }
                calls.add(new AgentMessage.ToolCall(toolCall.path("id").asText(UUID.randomUUID().toString()), fn.path("name").asText(), args));
            }
            return new ModelStep.CallTools(calls);
        }
        String content = message.path("content").asText("");
        List<String> bubbles = Arrays.stream(content.split("\\R\\s*" + BUBBLE_SEPARATOR + "\\s*(\\R|$)"))
                .map(String::strip).filter(value -> !value.isEmpty()).toList();
        if (bubbles.isEmpty()) throw new IllegalStateException(providerName + " devolvió una respuesta vacía.");
        return new ModelStep.Reply(bubbles);
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (JsonProcessingException impossible) { throw new IllegalStateException("No se pudo preparar la solicitud a " + providerName + "."); }
    }
}
