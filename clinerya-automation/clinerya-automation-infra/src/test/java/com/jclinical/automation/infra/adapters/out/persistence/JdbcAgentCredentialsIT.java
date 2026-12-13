package com.jclinical.automation.infra.adapters.out.persistence;

import com.jclinical.automation.domain.agent.AgentCredentials;
import com.jclinical.automation.domain.agent.AgentProvider;
import com.jclinical.core.security.crypto.FieldCipher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** IT opcional: requiere AUTOMATION_IT_JDBC_URL apuntando a una base temporal con migraciones aplicadas. */
@EnabledIfEnvironmentVariable(named = "AUTOMATION_IT_JDBC_URL", matches = ".+")
class JdbcAgentCredentialsIT {
    private static final UUID CLINIC = UUID.fromString("c1c1c1c1-0000-0000-0000-00000000a901");
    private static final LocalDateTime NOW = LocalDateTime.of(2026,12,15,10,0);
    private JdbcTemplate jdbc;
    private JdbcAgentCredentialsRepository repository;

    @BeforeEach void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("AUTOMATION_IT_JDBC_URL"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_USER","postgres"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_PASSWORD","")));
        jdbc.update("DELETE FROM automation.clinic_agent_credentials WHERE clinic_id=?",CLINIC);
        jdbc.update("DELETE FROM automation.clinic_channel_settings WHERE clinic_id=?",CLINIC);
        jdbc.update("INSERT INTO automation.clinic_channel_settings(clinic_id,gemini_model,prompt_mode,chat_retention_months,enabled) VALUES (?,?,'DEFAULT',12,false)",CLINIC,"gemini-4-hydrogen");
        repository = new JdbcAgentCredentialsRepository(jdbc,FieldCipher.fromConfiguration("test-field-key",null));
    }

    @AfterEach void cleanUp() {
        jdbc.update("DELETE FROM automation.clinic_agent_credentials WHERE clinic_id=?",CLINIC);
        jdbc.update("DELETE FROM automation.clinic_channel_settings WHERE clinic_id=?",CLINIC);
    }

    @Test void encryptsByProviderRetainsBothAndFindsTheSelectedActiveAgent() {
        repository.save(new AgentCredentials(CLINIC,AgentProvider.GEMINI,"gemini_test_1234","gemini-4-hydrogen"),NOW,null,null,NOW);
        repository.save(new AgentCredentials(CLINIC,AgentProvider.DEEPSEEK,"deepseek_test_5678","deepseek-flash"),null,NOW,null,NOW);
        repository.save(new AgentCredentials(CLINIC,AgentProvider.OPENROUTER,"openrouter_test_clinic_a","meta-llama/llama-3.1-8b-instruct"),null,NOW,null,NOW);
        jdbc.update("UPDATE automation.clinic_channel_settings SET active_agent='OPENROUTER' WHERE clinic_id=?",CLINIC);

        assertEquals("openrouter_test_clinic_a",repository.findActive(CLINIC).orElseThrow().apiKey());
        assertEquals("gemini_test_1234",repository.find(CLINIC,AgentProvider.GEMINI).orElseThrow().apiKey());
        assertEquals(NOW,repository.verifiedAt(CLINIC,AgentProvider.GEMINI));
        assertEquals(NOW,repository.noticeAcceptedAt(CLINIC,AgentProvider.DEEPSEEK));
        assertFalse(jdbc.queryForObject("SELECT api_key_enc FROM automation.clinic_agent_credentials WHERE clinic_id=? AND provider='GEMINI'",String.class,CLINIC).contains("gemini_test_1234"));
        repository.delete(CLINIC,AgentProvider.DEEPSEEK);
        assertTrue(repository.find(CLINIC,AgentProvider.DEEPSEEK).isEmpty());
        assertTrue(repository.find(CLINIC,AgentProvider.GEMINI).isPresent());
        assertTrue(repository.find(CLINIC,AgentProvider.OPENROUTER).isPresent());
    }

    @Test void anAgentWithoutVerificationOrNoticeReadsNullDates() {
        repository.save(new AgentCredentials(CLINIC,AgentProvider.DEEPSEEK,"deepseek_test_0000","deepseek-flash"),null,null,null,NOW);
        assertNull(repository.verifiedAt(CLINIC,AgentProvider.DEEPSEEK));
        assertNull(repository.noticeAcceptedAt(CLINIC,AgentProvider.DEEPSEEK));
        assertNull(repository.verifiedAt(CLINIC,AgentProvider.GEMINI));
    }
}
