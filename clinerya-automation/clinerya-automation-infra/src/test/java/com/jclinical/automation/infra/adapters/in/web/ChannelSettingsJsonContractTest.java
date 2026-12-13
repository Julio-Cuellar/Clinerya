package com.jclinical.automation.infra.adapters.in.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.jclinical.automation.domain.agent.AgentModelOption;
import com.jclinical.automation.domain.agent.AgentProvider;
import com.jclinical.automation.domain.model.PromptMode;
import com.jclinical.automation.domain.ports.in.ManageChannelSettingsUseCase.AgentView;
import com.jclinical.automation.domain.ports.in.ManageChannelSettingsUseCase.ChannelSettingsView;
import com.jclinical.automation.domain.ports.in.ManageChannelSettingsUseCase.ConnectionTestResult;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ChannelSettingsJsonContractTest {
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test void settingsJsonMatchesTheAgentContractAndOmitsLegacyGeminiFields() throws Exception {
        AgentView gemini = new AgentView(AgentProvider.GEMINI,"Gemini","gemini-4-hydrogen",
                List.of(new AgentModelOption("gemini-4-hydrogen","Gemini 4 Hydrogen")),true,"••••ABCD",
                "gemini-4-hydrogen",true,LocalDateTime.of(2026,12,15,10,0),false,null);
        AgentView deepseek = new AgentView(AgentProvider.DEEPSEEK,"DeepSeek","deepseek-flash",
                List.of(new AgentModelOption("deepseek-flash","DeepSeek Flash")),false,null,null,true,null,true,null);
        AgentView openrouter = new AgentView(AgentProvider.OPENROUTER,"OpenRouter","meta-llama/llama-3.1-8b-instruct",
                List.of(new AgentModelOption("meta-llama/llama-3.1-8b-instruct","Llama 3.1 8B")),false,null,null,true,null,true,null);
        ChannelSettingsView actualView = new ChannelSettingsView("106540352242922","118811881188",
                "••••7890","••••9876",AgentProvider.GEMINI,List.of(gemini,deepseek,openrouter),PromptMode.DEFAULT,null,
                "Asistente predeterminado","/api/v1/public/whatsapp/key","verify",12,true,
                LocalDateTime.of(2026,12,15,10,0),List.of(),null,null,"es_MX");
        JsonNode actual = mapper.valueToTree(actualView);
        JsonNode expected = mapper.readTree("""
                {"whatsappPhoneNumberId":"106540352242922","whatsappBusinessAccountId":"118811881188",
                 "accessTokenHint":"••••7890","appSecretHint":"••••9876","activeAgent":"GEMINI",
                 "agents":[{"provider":"GEMINI","displayName":"Gemini","defaultModel":"gemini-4-hydrogen",
                 "models":[{"id":"gemini-4-hydrogen","displayName":"Gemini 4 Hydrogen"}],"hasApiKey":true,
                 "apiKeyHint":"••••ABCD","model":"gemini-4-hydrogen","modelListed":true,"verifiedAt":"2026-12-15T10:00:00",
                 "requiresDataNotice":false,"dataNoticeAcceptedAt":null},{"provider":"DEEPSEEK","displayName":"DeepSeek",
                 "defaultModel":"deepseek-flash","models":[{"id":"deepseek-flash","displayName":"DeepSeek Flash"}],
                 "hasApiKey":false,"apiKeyHint":null,"model":null,"modelListed":true,"verifiedAt":null,
                 "requiresDataNotice":true,"dataNoticeAcceptedAt":null},{"provider":"OPENROUTER","displayName":"OpenRouter",
                 "defaultModel":"meta-llama/llama-3.1-8b-instruct","models":[{"id":"meta-llama/llama-3.1-8b-instruct","displayName":"Llama 3.1 8B"}],
                 "hasApiKey":false,"apiKeyHint":null,"model":null,"modelListed":true,"verifiedAt":null,
                 "requiresDataNotice":true,"dataNoticeAcceptedAt":null}],"promptMode":"DEFAULT","customPrompt":null,
                 "defaultPrompt":"Asistente predeterminado","webhookPath":"/api/v1/public/whatsapp/key","verifyToken":"verify",
                 "chatRetentionMonths":12,"enabled":true,"whatsappVerifiedAt":"2026-12-15T10:00:00","missingToEnable":[],
                 "patientTemplateName":null,"doctorTemplateName":null,"templateLanguage":"es_MX"}
                """);
        assertEquals(expected,actual);
    }

    @Test void connectionResultUsesWhatsAppAndActiveAgentProperties() throws Exception {
        JsonNode actual = mapper.valueToTree(new ConnectionTestResult(false,false,"sin credenciales",
                AgentProvider.DEEPSEEK,true,"conectado"));
        assertEquals(mapper.readTree("""
                {"whatsappTested":false,"whatsappOk":false,"whatsappDetail":"sin credenciales",
                "agentProvider":"DEEPSEEK","agentOk":true,"agentDetail":"conectado"}
                """),actual);
    }
}
