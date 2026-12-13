package com.jclinical.automation.infra.adapters.out.persistence;

import com.jclinical.automation.domain.telegram.TelegramSettings;
import com.jclinical.automation.domain.telegram.TelegramSettingsRepositoryPort;
import com.jclinical.core.security.crypto.FieldCipher;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

/** Persiste los dos secretos del bot cifrados en reposo. */
public class JdbcTelegramSettingsRepository implements TelegramSettingsRepositoryPort {
    private final JdbcTemplate jdbc;
    private final FieldCipher cipher;
    public JdbcTelegramSettingsRepository(JdbcTemplate jdbc, FieldCipher cipher) { this.jdbc = jdbc; this.cipher = cipher; }

    @Override public Optional<TelegramSettings> findByClinicId(UUID clinicId) { return one("clinic_id = ?", clinicId); }
    @Override public Optional<TelegramSettings> findByWebhookKey(String key) { return one("webhook_key = ?", key); }
    private Optional<TelegramSettings> one(String where, Object value) {
        return jdbc.query("SELECT * FROM automation.clinic_telegram_settings WHERE " + where,
                (rs, n) -> map(rs), value).stream().findFirst();
    }
    @Override public TelegramSettings save(TelegramSettings s) {
        jdbc.update("""
                INSERT INTO automation.clinic_telegram_settings
                (clinic_id, bot_token_enc, bot_username, webhook_key, webhook_secret_enc, webhook_registered_at,
                verified_at, webhook_verified_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (clinic_id) DO UPDATE SET bot_token_enc=EXCLUDED.bot_token_enc,
                bot_username=EXCLUDED.bot_username, webhook_key=EXCLUDED.webhook_key,
                webhook_secret_enc=EXCLUDED.webhook_secret_enc, webhook_registered_at=EXCLUDED.webhook_registered_at,
                verified_at=EXCLUDED.verified_at, webhook_verified_at=EXCLUDED.webhook_verified_at,
                updated_at=EXCLUDED.updated_at""", s.clinicId(), cipher.encrypt(s.botToken()), s.botUsername(),
                s.webhookKey(), cipher.encrypt(s.webhookSecret()), ts(s.webhookRegisteredAt()), ts(s.verifiedAt()),
                ts(s.webhookVerifiedAt()), ts(s.updatedAt()));
        return s;
    }
    @Override public void delete(UUID clinicId) { jdbc.update("DELETE FROM automation.clinic_telegram_settings WHERE clinic_id=?", clinicId); }
    private TelegramSettings map(ResultSet rs) throws SQLException {
        return new TelegramSettings(rs.getObject("clinic_id", UUID.class), cipher.decrypt(rs.getString("bot_token_enc")),
                rs.getString("bot_username"), rs.getString("webhook_key"), cipher.decrypt(rs.getString("webhook_secret_enc")),
                dt(rs.getTimestamp("webhook_registered_at")), dt(rs.getTimestamp("verified_at")),
                dt(rs.getTimestamp("webhook_verified_at")), dt(rs.getTimestamp("updated_at")));
    }
    private static Timestamp ts(LocalDateTime d) { return d == null ? null : Timestamp.valueOf(d); }
    private static LocalDateTime dt(Timestamp t) { return t == null ? null : t.toLocalDateTime(); }
}
