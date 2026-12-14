package com.jclinical.automation.domain.ports.out;

import com.jclinical.automation.domain.agent.AgentProvider;
import com.jclinical.automation.domain.ports.out.ChannelConnectionCheckPort.CheckResult;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChannelConnectionCheckPortTest {

    private static final ChannelConnectionCheckPort ONLY_GEMINI = new ChannelConnectionCheckPort() {
        @Override public CheckResult checkWhatsApp(String phoneNumberId, String accessToken) { return new CheckResult(true, "wa"); }
        @Override public CheckResult checkGemini(String apiKey, String model) { return new CheckResult(true, "gemini " + model); }
    };

    @Test
    void checkAgentDelegatesGeminiToTheLegacyMethod() {
        CheckResult result = ONLY_GEMINI.checkAgent(AgentProvider.GEMINI, "k", "gemini-4-hydrogen");
        assertTrue(result.ok());
        assertTrue(result.detail().contains("gemini-4-hydrogen"));
    }

    @Test
    void anAdapterThatDoesNotKnowAProviderAnswersNotSupportedWithoutThrowing() {
        CheckResult result = ONLY_GEMINI.checkAgent(AgentProvider.DEEPSEEK, "k", "deepseek-flash");
        assertFalse(result.ok());
        assertFalse(result.detail().contains("k\""));
    }
}
