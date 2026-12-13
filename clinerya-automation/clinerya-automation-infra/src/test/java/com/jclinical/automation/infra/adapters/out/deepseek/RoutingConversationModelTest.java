package com.jclinical.automation.infra.adapters.out.deepseek;

import com.jclinical.automation.domain.agent.AgentCredentials;
import com.jclinical.automation.domain.agent.AgentCredentialsPort;
import com.jclinical.automation.domain.agent.AgentMessage;
import com.jclinical.automation.domain.agent.AgentProvider;
import com.jclinical.automation.domain.agent.ConversationModelPort;
import com.jclinical.automation.domain.agent.ModelStep;
import com.jclinical.automation.domain.agent.ToolSpec;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RoutingConversationModelTest {
    @Test
    void routesToActiveProviderAndFailsWhenNoneIsConfigured() {
        UUID clinic = UUID.randomUUID();
        AgentCredentialsPort credentials = credentials(AgentProvider.DEEPSEEK);
        AtomicInteger geminiCalls = new AtomicInteger();
        AtomicInteger deepseekCalls = new AtomicInteger();
        ModelStep expected = new ModelStep.Reply(List.of("Hola"));
        ConversationModelPort gemini = (id, system, transcript, tools) -> { geminiCalls.incrementAndGet(); return expected; };
        ConversationModelPort deepseek = (id, system, transcript, tools) -> { deepseekCalls.incrementAndGet(); return expected; };
        RoutingConversationModel router = new RoutingConversationModel(credentials, gemini, deepseek);
        assertSame(expected, router.next(clinic, "s", List.of(new AgentMessage.User("hola")), List.of()));
        assertEquals(0, geminiCalls.get());
        assertEquals(1, deepseekCalls.get());
        RoutingConversationModel geminiRouter = new RoutingConversationModel(credentials(AgentProvider.GEMINI), gemini, deepseek);
        geminiRouter.next(clinic, "s", List.of(), List.of());
        assertEquals(1, geminiCalls.get());
        AtomicInteger openRouterCalls = new AtomicInteger();
        ConversationModelPort openRouter = (id, system, transcript, tools) -> { openRouterCalls.incrementAndGet(); return expected; };
        RoutingConversationModel openRouterRouter = new RoutingConversationModel(credentials(AgentProvider.OPENROUTER), gemini, deepseek, openRouter);
        assertSame(expected, openRouterRouter.next(clinic, "s", List.of(), List.of()));
        assertEquals(1, openRouterCalls.get());
        assertThrows(IllegalStateException.class, () -> new RoutingConversationModel(credentials(null), gemini, deepseek)
                .next(clinic, "s", List.of(), List.of()));
    }

    private static AgentCredentialsPort credentials(AgentProvider provider) {
        return new AgentCredentialsPort() {
            public Optional<AgentCredentials> findActive(UUID id) {
                return provider == null ? Optional.empty() : Optional.of(new AgentCredentials(id, provider, "deepseek_test_key", "model"));
            }
            public Optional<AgentCredentials> find(UUID id, AgentProvider selected) { return findActive(id); }
        };
    }
}
