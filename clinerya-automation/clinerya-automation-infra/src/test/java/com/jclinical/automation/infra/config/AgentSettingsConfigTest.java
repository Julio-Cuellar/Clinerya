package com.jclinical.automation.infra.config;

import com.jclinical.automation.domain.agent.AgentProvider;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AgentSettingsConfigTest {
    @Test void validatesBothProvidersDefaultsAndDuplicateIds() {
        var config = new AgentSettingsConfig();
        var properties = new AgentSettingsConfig.AgentProperties();
        properties.setGemini(definition("gemini-4-hydrogen",false,
                model("gemini-4-hydrogen","Gemini"),model("gemini-4-neon","Neon")));
        properties.setDeepseek(definition("deepseek-flash",true,model("deepseek-flash","Flash")));
        properties.setOpenrouter(definition("meta-llama/llama-3.1-8b-instruct",true,
                model("meta-llama/llama-3.1-8b-instruct","Llama 3.1 8B")));

        var catalog = config.agentCatalog(properties);
        assertEquals(List.of(AgentProvider.GEMINI,AgentProvider.DEEPSEEK,AgentProvider.OPENROUTER),catalog.agents().stream().map(a->a.provider()).toList());
        assertTrue(catalog.find(AgentProvider.OPENROUTER).orElseThrow().requiresDataNotice());
        assertTrue(catalog.find(AgentProvider.DEEPSEEK).orElseThrow().requiresDataNotice());
        assertFalse(catalog.accepts(AgentProvider.GEMINI,"deepseek-flash"));

        properties.setGemini(definition("other",false,model("gemini-4-hydrogen","Gemini")));
        assertThrows(IllegalStateException.class,()->config.agentCatalog(properties));
        properties.setGemini(definition("gemini-4-hydrogen",false,model("gemini-4-hydrogen","Gemini"),model("gemini-4-hydrogen","Duplicado")));
        assertThrows(IllegalStateException.class,()->config.agentCatalog(properties));
    }

    private static AgentSettingsConfig.AgentDefinition definition(String defaultModel,boolean notice,
                                                                  AgentSettingsConfig.ModelDefinition... models) {
        var value=new AgentSettingsConfig.AgentDefinition(); value.setDefaultModel(defaultModel);
        value.setRequiresDataNotice(notice); value.setModels(List.of(models)); return value;
    }
    private static AgentSettingsConfig.ModelDefinition model(String id,String name) {
        var value=new AgentSettingsConfig.ModelDefinition(); value.setId(id); value.setName(name); return value;
    }
}
