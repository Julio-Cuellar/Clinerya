package com.jclinical.automation.infra.config;

import com.jclinical.automation.domain.agent.AgentCatalogPort;
import com.jclinical.automation.domain.agent.AgentDescriptor;
import com.jclinical.automation.domain.agent.AgentModelOption;
import com.jclinical.automation.domain.agent.AgentProvider;
import com.jclinical.automation.domain.ports.out.TelegramReadinessPort;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Configuración validada del catálogo de modelos permitidos para Gemini y DeepSeek. */
@Configuration
@EnableConfigurationProperties(AgentSettingsConfig.AgentProperties.class)
public class AgentSettingsConfig {

    @Bean
    public AgentCatalogPort agentCatalog(AgentProperties properties) {
        return new ConfiguredAgentCatalog(properties);
    }

    @Bean
    @ConditionalOnMissingBean(TelegramReadinessPort.class)
    public TelegramReadinessPort unavailableTelegramReadiness() { return clinicId -> false; }

    @ConfigurationProperties(prefix = "app.automation.agents")
    public static class AgentProperties {
        private AgentDefinition gemini;
        private AgentDefinition deepseek;
        public AgentDefinition getGemini(){return gemini;} public void setGemini(AgentDefinition v){gemini=v;}
        public AgentDefinition getDeepseek(){return deepseek;} public void setDeepseek(AgentDefinition v){deepseek=v;}
    }

    public static class AgentDefinition {
        private String defaultModel;
        private boolean requiresDataNotice;
        private List<ModelDefinition> models = new ArrayList<>();
        public String getDefaultModel(){return defaultModel;} public void setDefaultModel(String v){defaultModel=v;}
        public boolean isRequiresDataNotice(){return requiresDataNotice;} public void setRequiresDataNotice(boolean v){requiresDataNotice=v;}
        public List<ModelDefinition> getModels(){return models;} public void setModels(List<ModelDefinition> v){models=v;}
    }
    public static class ModelDefinition {
        private String id;
        private String name;
        public String getId(){return id;} public void setId(String v){id=v;}
        public String getName(){return name;} public void setName(String v){name=v;}
    }

    private static final class ConfiguredAgentCatalog implements AgentCatalogPort {
        private final List<AgentDescriptor> agents;
        private final Map<AgentProvider, AgentDescriptor> byProvider = new EnumMap<>(AgentProvider.class);
        private ConfiguredAgentCatalog(AgentProperties p) {
            if (p.getGemini()==null || p.getDeepseek()==null) throw new IllegalStateException("El catálogo debe incluir Gemini y DeepSeek.");
            agents = List.of(descriptor(AgentProvider.GEMINI,p.getGemini()), descriptor(AgentProvider.DEEPSEEK,p.getDeepseek()));
            HashSet<String> allIds = new HashSet<>();
            agents.stream().flatMap(agent -> agent.models().stream()).forEach(model -> {
                if (!allIds.add(model.id())) throw new IllegalStateException("El catálogo contiene identificadores de modelo duplicados.");
            });
            agents.forEach(a -> byProvider.put(a.provider(),a));
        }
        private static AgentDescriptor descriptor(AgentProvider provider, AgentDefinition d) {
            List<ModelDefinition> definitions = d.getModels();
            if (definitions == null || definitions.isEmpty()) throw new IllegalStateException("Cada agente necesita modelos configurados.");
            HashSet<String> ids = new HashSet<>();
            List<AgentModelOption> models = definitions.stream().map(m -> {
                if (m == null || m.getId()==null || !ids.add(m.getId())) throw new IllegalStateException("El catálogo contiene identificadores de modelo duplicados o vacíos.");
                return new AgentModelOption(m.getId(),m.getName());
            }).toList();
            if (d.getDefaultModel()==null || models.stream().noneMatch(m -> m.id().equals(d.getDefaultModel())))
                throw new IllegalStateException("El modelo por defecto debe estar en la lista del agente.");
            return new AgentDescriptor(provider,d.getDefaultModel(),models,d.isRequiresDataNotice());
        }
        @Override public List<AgentDescriptor> agents(){return agents;}
        @Override public Optional<AgentDescriptor> find(AgentProvider provider){return Optional.ofNullable(byProvider.get(provider));}
    }
}
