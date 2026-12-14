package com.jclinical.automation.infra.adapters.out.persistence;

import com.jclinical.automation.domain.agent.AgentProvider;
import com.jclinical.automation.domain.model.ChannelSettings;
import com.jclinical.core.security.crypto.FieldCipher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** IT opcional: requiere AUTOMATION_IT_JDBC_URL apuntando a una base temporal con migraciones aplicadas. */
@EnabledIfEnvironmentVariable(named = "AUTOMATION_IT_JDBC_URL", matches = ".+")
class JdbcChannelSettingsIT {
    private static final UUID CLINIC = UUID.fromString("c1c1c1c1-0000-0000-0000-00000000a902");
    private JdbcTemplate jdbc;
    private JdbcChannelSettingsRepository repository;

    @BeforeEach void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("AUTOMATION_IT_JDBC_URL"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_PASSWORD", "")));
        jdbc.update("DELETE FROM automation.clinic_channel_settings WHERE clinic_id=?", CLINIC);
        repository = new JdbcChannelSettingsRepository(jdbc, FieldCipher.fromConfiguration("test-field-key", null));
    }

    @AfterEach void cleanUp() {
        jdbc.update("DELETE FROM automation.clinic_channel_settings WHERE clinic_id=?", CLINIC);
    }

    @Test void aClinicWithoutARowCanBeSavedWithoutLegacyGeminiColumnsAndKeepsItsActiveAgent() {
        repository.save(ChannelSettings.unconfigured(CLINIC).toBuilder().activeAgent(AgentProvider.DEEPSEEK).build());
        assertEquals(AgentProvider.DEEPSEEK, repository.findByClinicId(CLINIC).orElseThrow().activeAgent());
        repository.save(repository.findByClinicId(CLINIC).orElseThrow().toBuilder().activeAgent(null).build());
        assertNull(repository.findByClinicId(CLINIC).orElseThrow().activeAgent());
    }
}
