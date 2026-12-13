package com.jclinical.automation.infra.adapters.out.persistence;

import com.jclinical.automation.domain.agent.AgentCredentials;
import com.jclinical.automation.domain.agent.AgentCredentialsPort;
import com.jclinical.automation.domain.agent.AgentProvider;
import com.jclinical.core.security.crypto.FieldCipher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

/** Credenciales de agentes cifradas en reposo y particionadas por clínica y proveedor. */
@Repository
public class JdbcAgentCredentialsRepository implements AgentCredentialsPort {
    private final JdbcTemplate jdbc;
    private final FieldCipher cipher;

    public JdbcAgentCredentialsRepository(JdbcTemplate jdbc,
            @org.springframework.beans.factory.annotation.Qualifier("automationFieldCipher") FieldCipher cipher) {
        this.jdbc = jdbc;
        this.cipher = cipher;
    }

    @Override
    public Optional<AgentCredentials> findActive(UUID clinicId) {
        return jdbc.query("SELECT c.provider,c.api_key_enc,c.model FROM automation.clinic_channel_settings s " +
                        "JOIN automation.clinic_agent_credentials c ON c.clinic_id=s.clinic_id AND c.provider=s.active_agent " +
                        "WHERE s.clinic_id=? AND c.api_key_enc IS NOT NULL", (rs, n) -> credentials(clinicId,
                        AgentProvider.parse(rs.getString("provider")), rs.getString("api_key_enc"), rs.getString("model")), clinicId)
                .stream().findFirst();
    }

    @Override
    public Optional<AgentCredentials> find(UUID clinicId, AgentProvider provider) {
        return jdbc.query("SELECT api_key_enc,model FROM automation.clinic_agent_credentials WHERE clinic_id=? AND provider=? " +
                        "AND api_key_enc IS NOT NULL", (rs, n) -> credentials(clinicId, provider,
                        rs.getString("api_key_enc"), rs.getString("model")), clinicId, provider.name()).stream().findFirst();
    }

    @Override
    public void save(AgentCredentials c, LocalDateTime verifiedAt, LocalDateTime noticeAcceptedAt,
                     UUID updatedBy, LocalDateTime updatedAt) {
        jdbc.update("INSERT INTO automation.clinic_agent_credentials " +
                        "(clinic_id,provider,api_key_enc,model,verified_at,notice_accepted_at,updated_by,updated_at) " +
                        "VALUES (?,?,?,?,?,?,?,?) ON CONFLICT (clinic_id,provider) DO UPDATE SET " +
                        "api_key_enc=EXCLUDED.api_key_enc,model=EXCLUDED.model,verified_at=EXCLUDED.verified_at," +
                        "notice_accepted_at=EXCLUDED.notice_accepted_at,updated_by=EXCLUDED.updated_by,updated_at=EXCLUDED.updated_at",
                c.clinicId(), c.provider().name(), cipher.encrypt(c.apiKey()), c.model(), timestamp(verifiedAt),
                timestamp(noticeAcceptedAt), updatedBy, timestamp(updatedAt));
    }

    @Override
    public void delete(UUID clinicId, AgentProvider provider) {
        jdbc.update("DELETE FROM automation.clinic_agent_credentials WHERE clinic_id=? AND provider=?", clinicId, provider.name());
    }

    @Override
    public LocalDateTime verifiedAt(UUID clinicId, AgentProvider provider) {
        return timestampValue(clinicId, provider, "verified_at");
    }

    @Override
    public LocalDateTime noticeAcceptedAt(UUID clinicId, AgentProvider provider) {
        return timestampValue(clinicId, provider, "notice_accepted_at");
    }

    private LocalDateTime timestampValue(UUID clinicId, AgentProvider provider, String column) {
        return jdbc.query("SELECT " + column + " FROM automation.clinic_agent_credentials WHERE clinic_id=? AND provider=?",
                        (rs, n) -> localDateTime(rs.getTimestamp(1)), clinicId, provider.name()).stream().findFirst().orElse(null);
    }

    private AgentCredentials credentials(UUID id, AgentProvider provider, String key, String model) {
        return new AgentCredentials(id, provider, cipher.decrypt(key), model);
    }

    private static Timestamp timestamp(LocalDateTime value) { return value == null ? null : Timestamp.valueOf(value); }
    private static LocalDateTime localDateTime(Timestamp value) { return value == null ? null : value.toLocalDateTime(); }
}
