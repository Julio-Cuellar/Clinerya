package com.jclinical.automation.domain.service;

import com.jclinical.automation.domain.agent.*;
import com.jclinical.automation.domain.model.ChannelSettings;
import com.jclinical.automation.domain.ports.in.ManageChannelSettingsUseCase.AgentPreferences;
import com.jclinical.automation.domain.ports.in.ManageChannelSettingsUseCase;
import com.jclinical.automation.domain.ports.out.*;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ChannelSettingsServiceTest {
    public static class InMemorySettings implements ChannelSettingsRepositoryPort {
        public final Map<UUID, ChannelSettings> stored = new HashMap<>();
        public Optional<ChannelSettings> findByClinicId(UUID id){return Optional.ofNullable(stored.get(id));}
        public Optional<ChannelSettings> findByPhoneNumberId(String id){return stored.values().stream().filter(s->Objects.equals(id,s.whatsappPhoneNumberId())).findFirst();}
        public Optional<ChannelSettings> findByWebhookKey(String key){return stored.values().stream().filter(s->Objects.equals(key,s.webhookKey())).findFirst();}
        public ChannelSettings save(ChannelSettings s){stored.put(s.clinicId(),s);return s;}
        public List<ChannelSettings> findAll(){return List.copyOf(stored.values());}
    }
    private final UUID clinic = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();
    private final Map<UUID, ChannelSettings> settings = new HashMap<>();
    private final Map<AgentProvider, AgentCredentials> stored = new EnumMap<>(AgentProvider.class);
    private final Map<AgentProvider, LocalDateTime> verified = new EnumMap<>(AgentProvider.class);
    private final Map<AgentProvider, LocalDateTime> notices = new EnumMap<>(AgentProvider.class);
    private ChannelSettingsService service;

    @BeforeEach void setup() {
        ChannelSettingsRepositoryPort repository = new ChannelSettingsRepositoryPort() {
            public Optional<ChannelSettings> findByClinicId(UUID id){return Optional.ofNullable(settings.get(id));}
            public Optional<ChannelSettings> findByPhoneNumberId(String id){return Optional.empty();}
            public Optional<ChannelSettings> findByWebhookKey(String key){return Optional.empty();}
            public ChannelSettings save(ChannelSettings value){settings.put(value.clinicId(),value);return value;}
            public List<ChannelSettings> findAll(){return List.copyOf(settings.values());}
        };
        AgentCredentialsPort creds = new AgentCredentialsPort() {
            public Optional<AgentCredentials> findActive(UUID id){return Optional.empty();}
            public Optional<AgentCredentials> find(UUID id,AgentProvider p){return Optional.ofNullable(stored.get(p));}
            public void save(AgentCredentials c,LocalDateTime v,LocalDateTime n,UUID actor,LocalDateTime at){stored.put(c.provider(),c);verified.put(c.provider(),v);notices.put(c.provider(),n);}
            public void delete(UUID id,AgentProvider p){stored.remove(p);verified.remove(p);}
            public LocalDateTime verifiedAt(UUID id,AgentProvider p){return verified.get(p);}
            public LocalDateTime noticeAcceptedAt(UUID id,AgentProvider p){return notices.get(p);}
        };
        AgentCatalogPort catalog = new AgentCatalogPort() {
            private final List<AgentDescriptor> all = List.of(
                    new AgentDescriptor(AgentProvider.GEMINI,"gemini-4-hydrogen",List.of(new AgentModelOption("gemini-4-hydrogen","Gemini 4 Hydrogen")),false),
                    new AgentDescriptor(AgentProvider.DEEPSEEK,"deepseek-flash",List.of(new AgentModelOption("deepseek-flash","DeepSeek Flash")),true),
                    new AgentDescriptor(AgentProvider.OPENROUTER,"meta-llama/llama-3.1-8b-instruct",List.of(new AgentModelOption("meta-llama/llama-3.1-8b-instruct","Llama 3.1 8B")),true));
            public List<AgentDescriptor> agents(){return all;}
            public Optional<AgentDescriptor> find(AgentProvider provider){return all.stream().filter(a->a.provider()==provider).findFirst();}
        };
        ChannelConnectionCheckPort checks = new ChannelConnectionCheckPort() {
            public CheckResult checkWhatsApp(String phone,String token){return new CheckResult(true,"ok");}
            public CheckResult checkGemini(String key,String model){return new CheckResult(true,"ok");}
            public CheckResult checkAgent(AgentProvider p,String key,String model){return new CheckResult(true,"ok");}
        };
        StaffPermissionCheckerPort permissions = (c,u,p) -> p == StaffPermission.MANAGE_INTEGRATIONS;
        service = new ChannelSettingsService(repository,(c,u,a,t)->{},checks,permissions,()->"random",Clock.fixed(
                LocalDateTime.of(2026,12,15,10,0).toInstant(ZoneOffset.UTC),ZoneOffset.UTC),catalog,creds,id->false);
    }

    @Test void returnsConfiguredAgentCatalogAndNullActiveSelection() {
        var view = service.getSettings(user,clinic);
        assertNull(view.activeAgent());
        assertEquals(List.of(AgentProvider.GEMINI,AgentProvider.DEEPSEEK,AgentProvider.OPENROUTER),view.agents().stream().map(a->a.provider()).toList());
        assertTrue(view.agents().get(1).requiresDataNotice());
    }

    @Test void openRouterRequiresNoticeAndRemovingItsKeyUsesItsProvider() {
        assertThrows(IllegalArgumentException.class, () -> service.updateAgent(user, clinic,
                new AgentPreferences(AgentProvider.OPENROUTER,"meta-llama/llama-3.1-8b-instruct","openrouter_test_clinic_a",false)));
        service.updateAgent(user, clinic, new AgentPreferences(AgentProvider.OPENROUTER,
                "meta-llama/llama-3.1-8b-instruct","openrouter_test_clinic_a",true));
        service.removeSecret(user, clinic, ManageChannelSettingsUseCase.SecretKind.OPENROUTER_API_KEY);
        assertFalse(stored.containsKey(AgentProvider.OPENROUTER));
    }

    @Test void requiresCatalogModelAndFirstUseDataNotice() {
        assertThrows(IllegalArgumentException.class,()->service.updateAgent(user,clinic,
                new AgentPreferences(AgentProvider.DEEPSEEK,"unsupported","deepseek_test_key",true)));
        assertThrows(IllegalArgumentException.class,()->service.updateAgent(user,clinic,
                new AgentPreferences(AgentProvider.DEEPSEEK,"deepseek-flash","deepseek_test_key",false)));
        var view=service.updateAgent(user,clinic,new AgentPreferences(AgentProvider.DEEPSEEK,"deepseek-flash","deepseek_test_key",true));
        assertEquals(AgentProvider.DEEPSEEK,view.activeAgent());
        assertEquals("••••_key",view.agents().get(1).apiKeyHint());
        assertNotNull(view.agents().get(1).dataNoticeAcceptedAt());
        assertNull(view.agents().get(1).verifiedAt());
    }

    @Test void connectionTestVerifiesOnlyActiveAgentAndWhatsAppWhenConfigured() {
        service.updateAgent(user,clinic,new AgentPreferences(AgentProvider.GEMINI,"gemini-4-hydrogen","gemini_test_key",false));
        var result=service.testConnection(user,clinic);
        assertFalse(result.whatsappTested());
        assertEquals(AgentProvider.GEMINI,result.agentProvider());
        assertTrue(result.agentOk());
        assertNotNull(service.getSettings(user,clinic).agents().get(0).verifiedAt());
    }
}
