package com.jclinical.automation.infra.adapters.out.openrouter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.automation.domain.agent.AgentCredentials;
import com.jclinical.automation.domain.agent.AgentCredentialsPort;
import com.jclinical.automation.domain.agent.AgentMessage;
import com.jclinical.automation.domain.agent.AgentProvider;
import com.jclinical.automation.domain.agent.ModelStep;
import com.jclinical.automation.domain.agent.ToolSpec;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class OpenRouterConversationModelTest {
    @Test
    void retriesOnceForTransientErrorsAndSanitizesRejections() {
        String key = "openrouter_test_clinic_a";
        UUID clinic = UUID.randomUUID();
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        AgentCredentialsPort credentials = new AgentCredentialsPort() {
            public Optional<AgentCredentials> findActive(UUID id) { return find(id, AgentProvider.OPENROUTER); }
            public Optional<AgentCredentials> find(UUID id, AgentProvider provider) {
                return Optional.of(new AgentCredentials(id, AgentProvider.OPENROUTER, key, "meta-llama/llama-3.1-8b-instruct"));
            }
        };
        OpenRouterConversationModel model = new OpenRouterConversationModel(builder.build(), new ObjectMapper(),
                "https://openrouter.test/api/v1", credentials, Duration.ZERO);
        String endpoint = "https://openrouter.test/api/v1/chat/completions";
        server.expect(requestTo(endpoint)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        server.expect(requestTo(endpoint)).andRespond(withSuccess("{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}", MediaType.APPLICATION_JSON));
        assertEquals(new ModelStep.Reply(List.of("ok")), model.next(clinic, "s", List.of(new AgentMessage.User("hola")), List.of()));
        server.reset();
        RestClient.Builder rejectedBuilder = RestClient.builder();
        server = MockRestServiceServer.bindTo(rejectedBuilder).build();
        OpenRouterConversationModel rejectedModel = new OpenRouterConversationModel(rejectedBuilder.build(), new ObjectMapper(), "https://openrouter.test/api/v1", credentials, Duration.ZERO);
        server.expect(ExpectedCount.once(), requestTo(endpoint)).andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                .contentType(MediaType.APPLICATION_JSON).body("provider echoed " + key));
        RuntimeException error = assertThrows(RuntimeException.class,
                () -> rejectedModel.next(clinic, "s", List.of(new AgentMessage.User("hola")), List.of()));
        assertTrue(error.getMessage().contains("OpenRouter"));
        assertFalse(error.getMessage().contains(key));
        assertFalse(error.getMessage().contains("provider echoed"));
        server.verify();
    }

    @Test
    void sendsOpenAiToolsWithTitleWithoutDeepSeekThinkingAndParsesToolCalls() throws Exception {
        String key = "openrouter_test_clinic_a";
        UUID clinic = UUID.randomUUID();
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        AgentCredentialsPort credentials = new AgentCredentialsPort() {
            public Optional<AgentCredentials> findActive(UUID id) { return find(id, AgentProvider.OPENROUTER); }
            public Optional<AgentCredentials> find(UUID id, AgentProvider provider) {
                return id.equals(clinic) && provider == AgentProvider.OPENROUTER
                        ? Optional.of(new AgentCredentials(id, provider, key, "deepseek/deepseek-v4.1-flash")) : Optional.empty();
            }
        };
        OpenRouterConversationModel model = new OpenRouterConversationModel(builder.build(), new ObjectMapper(),
                "https://openrouter.test/api/v1", credentials, Duration.ZERO);
        AtomicReference<String> body = new AtomicReference<>();
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andExpect(header("Authorization", "Bearer " + key)).andExpect(header("X-Title", "Clinerya"))
                .andExpect(request -> body.set(request.getBody().toString()))
                .andRespond(withSuccess("""
                        {"choices":[{"message":{"role":"assistant","content":"","tool_calls":[
                          {"id":"or-call-1","type":"function","function":{"name":"lookup","arguments":"{\\"days\\":2}"}}
                        ]}}]}
                        """, MediaType.APPLICATION_JSON));

        ModelStep.CallTools result = (ModelStep.CallTools) model.next(clinic, "s", List.of(new AgentMessage.User("hola")),
                List.of(new ToolSpec("lookup", "Busca", List.of(new ToolSpec.Parameter("days", "integer", "días", true)))));
        JsonNode request = new ObjectMapper().readTree(body.get());
        assertEquals("deepseek/deepseek-v4.1-flash", request.path("model").asText());
        assertEquals("auto", request.path("tool_choice").asText());
        assertTrue(request.path("thinking").isMissingNode());
        assertEquals("or-call-1", result.calls().getFirst().id());
        assertEquals(2, ((Number) result.calls().getFirst().arguments().get("days")).intValue());
        assertFalse(body.get().contains(key));
        server.verify();
    }
}
