package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.core.security.crypto.FieldCipher;
import com.jclinical.payments.domain.account.PeyCredentials;
import com.jclinical.payments.domain.secret.PeyApiKey;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;
import org.springframework.jdbc.core.RowMapper;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** SQL y mapeo sin base de datos. Las restricciones de PostgreSQL se ejercitan en el IT. */
class JdbcClinicPeyCredentialsRepositoryTest {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID USER = UUID.fromString("f0000000-0000-0000-0000-000000000001");
    private static final String WEBHOOK_KEY = "test-url-" + "a".repeat(34);
    private static final PeyApiKey API_KEY = PeyApiKey.of("pey_test_credentials");
    private static final String SECRET = "whsec_dGVzdC13ZWJob29r";
    private static final OffsetDateTime CONNECTED = OffsetDateTime.parse("2026-12-12T14:30:00-06:00");
    private static final OffsetDateTime WEBHOOK_VERIFIED = CONNECTED.plusMinutes(1);

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final FieldCipher cipher = mock(FieldCipher.class);
    private final JdbcClinicPeyCredentialsRepository repository = new JdbcClinicPeyCredentialsRepository(jdbc, cipher);
    private final PreparedStatement statement = mock(PreparedStatement.class);

    @Test
    @SuppressWarnings("unchecked")
    void findsByClinicAndDecryptsTheRow() throws SQLException {
        ResultSet row = mock(ResultSet.class);
        when(row.getObject("clinic_id", UUID.class)).thenReturn(CLINIC);
        when(row.getString("api_key_enc")).thenReturn("cifrado_api");
        when(row.getString("webhook_secret_enc")).thenReturn("cifrado_webhook");
        when(row.getString("webhook_key")).thenReturn(WEBHOOK_KEY);
        when(row.getObject("connection_verified_at", OffsetDateTime.class)).thenReturn(CONNECTED);
        when(row.getObject("webhook_verified_at", OffsetDateTime.class)).thenReturn(WEBHOOK_VERIFIED);
        when(cipher.decrypt("cifrado_api")).thenReturn(API_KEY.reveal());
        when(cipher.decrypt("cifrado_webhook")).thenReturn(SECRET);
        when(jdbc.query(anyString(), any(PreparedStatementSetter.class), any(RowMapper.class)))
                .thenAnswer(call -> List.of(call.<RowMapper<PeyCredentials>>getArgument(2).mapRow(row, 0)));

        assertThat(repository.findByClinic(CLINIC)).contains(new PeyCredentials(
                CLINIC, API_KEY, SECRET, WEBHOOK_KEY, CONNECTED.toInstant(), WEBHOOK_VERIFIED.toInstant()));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<PreparedStatementSetter> bind = ArgumentCaptor.forClass(PreparedStatementSetter.class);
        verify(jdbc).query(sql.capture(), bind.capture(), any(RowMapper.class));
        assertThat(sql.getValue()).contains("FROM payments.clinic_pey_credentials", "WHERE clinic_id = ?");
        bind.getValue().setValues(statement);
        verify(statement).setObject(1, CLINIC);
    }

    @Test
    @SuppressWarnings("unchecked")
    void looksUpTheExactWebhookKeyAndReturnsEmptyWhenAbsent() throws SQLException {
        when(jdbc.query(anyString(), any(PreparedStatementSetter.class), any(RowMapper.class))).thenReturn(List.of());

        assertThat(repository.findByWebhookKey(WEBHOOK_KEY)).isEqualTo(Optional.empty());

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<PreparedStatementSetter> bind = ArgumentCaptor.forClass(PreparedStatementSetter.class);
        verify(jdbc).query(sql.capture(), bind.capture(), any(RowMapper.class));
        assertThat(sql.getValue()).contains("WHERE webhook_key = ?");
        bind.getValue().setValues(statement);
        verify(statement).setObject(1, WEBHOOK_KEY);
    }

    @Test
    void upsertsEncryptedValuesWithASha256FingerprintAndUtcInstants() throws SQLException {
        when(cipher.encrypt(API_KEY.reveal())).thenReturn("cifrado_api");
        when(cipher.encrypt(SECRET)).thenReturn("cifrado_webhook");

        repository.save(new PeyCredentials(
                CLINIC, API_KEY, SECRET, WEBHOOK_KEY, CONNECTED.toInstant(), WEBHOOK_VERIFIED.toInstant()), USER);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<PreparedStatementSetter> bind = ArgumentCaptor.forClass(PreparedStatementSetter.class);
        verify(jdbc).update(sql.capture(), bind.capture());
        assertThat(sql.getValue()).contains("INSERT INTO payments.clinic_pey_credentials",
                "ON CONFLICT (clinic_id) DO UPDATE", "api_key_fingerprint = EXCLUDED.api_key_fingerprint",
                "version = payments.clinic_pey_credentials.version + 1");
        bind.getValue().setValues(statement);
        verify(statement).setObject(1, CLINIC);
        verify(statement).setString(2, "cifrado_api");
        verify(statement).setString(3, "cifrado_webhook");
        verify(statement).setString(4, WEBHOOK_KEY);
        verify(statement).setString(5, "7443c1213535de3f68d054fdd8daa74f2b3ea571e171913053642397872f7e6b");
        verify(statement).setObject(6, CONNECTED.withOffsetSameInstant(ZoneOffset.UTC));
        verify(statement).setObject(7, WEBHOOK_VERIFIED.withOffsetSameInstant(ZoneOffset.UTC));
        verify(statement).setObject(8, USER);
    }

    @Test
    void marksWebhookVerifiedOnlyIfItHasNotBeenVerified() {
        Instant at = WEBHOOK_VERIFIED.toInstant();

        repository.markWebhookVerified(CLINIC, at);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), eq(at.atOffset(ZoneOffset.UTC)), eq(CLINIC));
        assertThat(sql.getValue()).contains("SET webhook_verified_at = ?",
                "WHERE clinic_id = ? AND webhook_verified_at IS NULL");
    }
}
