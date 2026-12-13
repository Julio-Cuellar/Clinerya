package com.jclinical.automation.infra.adapters.out.gemini;

import com.jclinical.automation.domain.agent.AgentCredentials;
import com.jclinical.automation.domain.agent.AgentProvider;
import com.jclinical.automation.domain.model.ChannelSettings;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LegacyGeminiCredentialsTest {

    private final UUID clinic = UUID.randomUUID();

    @Test
    void geminiCredentialsComeFromTheLegacyChannelSettingsColumns() {
        var settings = new GeminiIntentInterpreterTest.SettingsById(Map.of(clinic,
                ChannelSettings.unconfigured(clinic).toBuilder().geminiApiKey("gemini_test_key").geminiModel("gemini-x").build()));
        var bridge = new LegacyGeminiCredentials(id -> Optional.ofNullable(settings.byClinic().get(id)));
        AgentCredentials found = bridge.find(clinic, AgentProvider.GEMINI).orElseThrow();
        assertEquals("gemini_test_key", found.apiKey());
        assertEquals("gemini-x", found.model());
        assertEquals(found, bridge.findActive(clinic).orElseThrow());
    }

    @Test
    void withoutKeyOrForAnotherProviderThereAreNoCredentials() {
        var bridge = new LegacyGeminiCredentials(id -> Optional.of(ChannelSettings.unconfigured(id)));
        assertTrue(bridge.find(clinic, AgentProvider.GEMINI).isEmpty());
        assertTrue(bridge.find(clinic, AgentProvider.DEEPSEEK).isEmpty());
        assertTrue(bridge.findActive(clinic).isEmpty());
    }
}
