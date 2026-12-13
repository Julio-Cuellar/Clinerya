package com.jclinical.automation.infra.adapters.out.deepseek;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.automation.domain.agent.AgentCredentials;
import com.jclinical.automation.domain.agent.AgentCredentialsPort;
import com.jclinical.automation.domain.agent.AgentMessage;
import com.jclinical.automation.domain.agent.AgentProvider;
import com.jclinical.automation.domain.agent.ModelStep;
import com.jclinical.automation.domain.agent.ToolSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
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
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class DeepSeekConversationModelTest {
    private static final String KEY = "deepseek_test_key_123";
    private static final String URL = "https://api.deepseek.test/chat/completions";
    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID clinic = UUID.randomUUID();
    private MockRestServiceServer server;
    private DeepSeekConversationModel model;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        AgentCredentialsPort credentials = new AgentCredentialsPort() {
            public Optional<AgentCredentials> findActive(UUID id) { return find(id, AgentProvider.DEEPSEEK); }
            public Optional<AgentCredentials> find(UUID id, AgentProvider provider) {
                return id.equals(clinic) && provider == AgentProvider.DEEPSEEK
                        ? Optional.of(new AgentCredentials(id, provider, KEY, "deepseek-flash")) : Optional.empty();
            }
        };
        model = new DeepSeekConversationModel(builder.build(), mapper, "https://api.deepseek.test", credentials, Duration.ZERO);
    }

    @Test
    void encodesChatToolsNotesAndNonThinkingModeAndParsesToolCalls() throws Exception {
        AtomicReference<String> request = new AtomicReference<>();
        server.expect(requestTo(URL)).andExpect(header("Authorization", "Bearer " + KEY))
                .andExpect(r -> request.set(r.getBody().toString()))
                .andRespond(withSuccess("""
                        {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[
                          {"id":"call-1","type":"function","function":{"name":"lookup","arguments":"{\\"days\\":2}"}}
                        ]},"finish_reason":"tool_calls"}]}
                        """, MediaType.APPLICATION_JSON));
        List<AgentMessage> history = List.of(new AgentMessage.User("hola"), new AgentMessage.ToolCall("call-old", "lookup", Map.of("days", 1)),
                new AgentMessage.ToolResult("call-old", "lookup", Map.of("ok", true)), new AgentMessage.Note("usa dato confirmado"));
        ModelStep step = model.next(clinic, "instrucciones", history,
                List.of(new ToolSpec("lookup", "Busca", List.of(new ToolSpec.Parameter("days", "integer", "días", true)))));
        JsonNode body = mapper.readTree(request.get());
        assertEquals("deepseek-flash", body.path("model").asText());
        assertEquals("disabled", body.at("/thinking/type").asText());
        assertEquals("auto", body.path("tool_choice").asText());
        assertEquals("integer", body.at("/tools/0/function/parameters/properties/days/type").asText());
        assertEquals("tool", body.at("/messages/3/role").asText());
        assertTrue(body.at("/messages/4/content").asText().contains("usa dato confirmado"));
        assertFalse(request.get().contains(KEY));
        ModelStep.CallTools call = (ModelStep.CallTools) step;
        assertEquals("call-1", call.calls().getFirst().id());
        assertEquals(2, ((Number) call.calls().getFirst().arguments().get("days")).intValue());
        server.verify();
    }

    @Test
    void splitsTextIntoBubblesAndRequiresClinicKey() {
        server.expect(requestTo(URL)).andRespond(withSuccess("{\"choices\":[{\"message\":{\"content\":\"Hola\\n---\\nListo\"}}]}", MediaType.APPLICATION_JSON));
        assertEquals(new ModelStep.Reply(List.of("Hola", "Listo")), model.next(clinic, "s", List.of(new AgentMessage.User("hola")), List.of()));
        assertThrows(IllegalStateException.class, () -> model.next(UUID.randomUUID(), "s", List.of(), List.of()));
        server.verify();
    }

    @Test
    void retriesOnlyRateLimitsAndServerErrorsAndDoesNotLeakProviderBody() {
        server.expect(ExpectedCount.twice(), requestTo(URL)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE)
                .contentType(MediaType.APPLICATION_JSON).body("secret=" + KEY));
        RuntimeException error = assertThrows(RuntimeException.class,
                () -> model.next(clinic, "s", List.of(new AgentMessage.User("hola")), List.of()));
        assertFalse(error.getMessage().contains(KEY));
        server.verify();
    }

    @Test
    void retriesOneRateLimitAndDoesNotRetryClientErrors() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        server.expect(requestTo(URL)).andRespond(withSuccess("{\"choices\":[{\"message\":{\"content\":\"listo\"}}]}", MediaType.APPLICATION_JSON));
        assertEquals(new ModelStep.Reply(List.of("listo")), model.next(clinic, "s", List.of(new AgentMessage.User("hola")), List.of()));
        server.reset();
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        AgentCredentialsPort fixed = new AgentCredentialsPort() {
            public Optional<AgentCredentials> findActive(UUID id) { return Optional.empty(); }
            public Optional<AgentCredentials> find(UUID id, AgentProvider provider) { return Optional.of(new AgentCredentials(id, provider, KEY, "deepseek-flash")); }
        };
        model = new DeepSeekConversationModel(builder.build(), mapper, "https://api.deepseek.test", fixed, Duration.ZERO);
        server.expect(ExpectedCount.once(), requestTo(URL)).andRespond(withStatus(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_JSON).body("deepseek_test_key_123 echoed"));
        RuntimeException rejected = assertThrows(RuntimeException.class,
                () -> model.next(clinic, "s", List.of(new AgentMessage.User("hola")), List.of()));
        assertFalse(rejected.getMessage().contains(KEY));
        server.verify();
    }
}
