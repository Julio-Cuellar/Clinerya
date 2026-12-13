package com.jclinical.automation.domain.agent;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentProviderTest {

    @Test
    void theThreeAgentsAreListedByTheirVisibleNameAndWireOrder() {
        assertEquals("Gemini", AgentProvider.GEMINI.displayName());
        assertEquals("DeepSeek", AgentProvider.DEEPSEEK.displayName());
        assertEquals("OpenRouter", AgentProvider.OPENROUTER.displayName());
        assertEquals(3, AgentProvider.values().length);
    }

    @Test
    void parseAcceptsTheWireNameAndRejectsAnythingElse() {
        assertEquals(AgentProvider.DEEPSEEK, AgentProvider.parse("DEEPSEEK"));
        assertEquals(AgentProvider.OPENROUTER, AgentProvider.parse("OPENROUTER"));
        assertThrows(IllegalArgumentException.class, () -> AgentProvider.parse("gemini "));
        assertThrows(IllegalArgumentException.class, () -> AgentProvider.parse(null));
        assertThrows(IllegalArgumentException.class, () -> AgentProvider.parse("OPENAI"));
    }

    @Test
    void credentialsNeverShowTheKeyWhenPrinted() {
        var credentials = new AgentCredentials(UUID.randomUUID(), AgentProvider.GEMINI, "gemini_test_key_123", "gemini-4-hydrogen");
        assertFalse(credentials.toString().contains("gemini_test_key_123"));
        assertTrue(credentials.toString().contains("gemini-4-hydrogen"));
    }

    @Test
    void catalogDescriptorAcceptsOnlyItsOwnModels() {
        var gemini = new AgentDescriptor(AgentProvider.GEMINI, "gemini-4-hydrogen", java.util.List.of(
                new AgentModelOption("gemini-4-hydrogen", "Gemini 4 Hydrogen"),
                new AgentModelOption("gemini-4-neon", "Gemini 4 Neon")));
        assertTrue(gemini.accepts("gemini-4-neon"));
        assertFalse(gemini.accepts("deepseek-flash"));
        assertFalse(gemini.accepts(null));
        assertThrows(IllegalArgumentException.class, () -> new AgentDescriptor(AgentProvider.GEMINI, "otro", java.util.List.of(
                new AgentModelOption("gemini-4-neon", "Gemini 4 Neon"))));
    }
}
