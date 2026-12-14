package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.core.security.crypto.FieldCipher;
import com.jclinical.payments.domain.account.DuplicatePeyApiKeyException;
import com.jclinical.payments.domain.account.PeyCredentials;
import com.jclinical.payments.domain.secret.PeyApiKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.util.Throwables.getStackTrace;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PostgreSQL real con F1 aplicada. Usa una base desechable: vacía la tabla de credenciales. */
@EnabledIfEnvironmentVariable(named = "PAYMENTS_IT_JDBC_URL", matches = ".+")
class JdbcClinicPeyCredentialsRepositoryIT {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID OTHER_CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000002");
    private static final UUID USER = UUID.fromString("f0000000-0000-0000-0000-000000000001");
    private static final PeyApiKey API_KEY = PeyApiKey.of("pey_test_credentials");
    private static final String SECRET = "whsec_dGVzdC13ZWJob29r";
    private static final String WEBHOOK_KEY = "test-url-" + "a".repeat(34);
    private static final String OTHER_WEBHOOK_KEY = "test-url-" + "b".repeat(34);
    private static final Instant VERIFIED = Instant.parse("2026-12-12T20:30:00Z");
    private static final FieldCipher CIPHER = FieldCipher.fromConfiguration("pey_test_master_key", null);

    private JdbcTemplate jdbc;
    private JdbcClinicPeyCredentialsRepository repository;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("PAYMENTS_IT_JDBC_URL"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_PASSWORD", "")));
        jdbc.update("DELETE FROM payments.clinic_pey_credentials");
        repository = new JdbcClinicPeyCredentialsRepository(jdbc, CIPHER);
    }

    @Test
    void roundTripsBothSecretsAndStoresOnlyCiphertext() {
        PeyCredentials credentials = new PeyCredentials(CLINIC, API_KEY, SECRET, WEBHOOK_KEY, VERIFIED, VERIFIED);

        repository.save(credentials, USER);

        PeyCredentials found = repository.findByClinic(CLINIC).orElseThrow();
        assertThat(found).isEqualTo(credentials);
        assertTrue(SECRET.equals(found.webhookSecret()));
        jdbc.queryForObject("""
                SELECT api_key_enc, webhook_secret_enc, updated_by, version, created_at, updated_at
                FROM payments.clinic_pey_credentials WHERE clinic_id = ?
                """, (row, rowNum) -> {
                    assertCiphertext(row.getString("api_key_enc"), API_KEY.reveal());
                    assertCiphertext(row.getString("webhook_secret_enc"), SECRET);
                    assertThat(row.getObject("updated_by", UUID.class)).isEqualTo(USER);
                    assertThat(row.getLong("version")).isZero();
                    assertThat(row.getTimestamp("created_at")).isEqualTo(row.getTimestamp("updated_at"));
                    return rowNum;
                }, CLINIC);
    }

    @Test
    void rejectsTheSameApiKeyForAnotherClinic() {
        repository.save(new PeyCredentials(CLINIC, API_KEY, null, WEBHOOK_KEY, null, null), USER);

        DuplicatePeyApiKeyException failure = assertThrows(DuplicatePeyApiKeyException.class,
                () -> repository.save(new PeyCredentials(OTHER_CLINIC, API_KEY, null, OTHER_WEBHOOK_KEY, null, null), USER));

        assertThat(failure).hasNoCause();
        assertThat(repository.findByClinic(OTHER_CLINIC)).isEmpty();
    }

    @Test
    void propagatesAWebhookKeyCollisionAsADatabaseErrorWithoutSecretValues() {
        repository.save(PeyCredentials.empty(CLINIC, WEBHOOK_KEY), USER);

        DuplicateKeyException failure = assertThrows(DuplicateKeyException.class,
                () -> repository.save(PeyCredentials.empty(OTHER_CLINIC, WEBHOOK_KEY), USER));

        assertThat(getStackTrace(failure)).contains("23505").doesNotContain(WEBHOOK_KEY);
    }

    @Test
    void propagatesACheckViolationAsADatabaseErrorWithoutRowValues() {
        String shortKey = "test-short-webhook-key";

        DataIntegrityViolationException failure = assertThrows(DataIntegrityViolationException.class,
                () -> repository.save(new PeyCredentials(CLINIC, API_KEY, SECRET, shortKey, null, null), USER));

        assertThat(getStackTrace(failure)).contains("23514").doesNotContain(shortKey, FieldCipher.PREFIX_V2);
    }

    @Test
    void savingWithoutSecretsClearsTheCiphertextsAndReleasesTheFingerprint() {
        repository.save(new PeyCredentials(CLINIC, API_KEY, SECRET, WEBHOOK_KEY, null, null), USER);

        PeyCredentials empty = PeyCredentials.empty(CLINIC, WEBHOOK_KEY);
        repository.save(empty, USER);

        assertThat(repository.findByClinic(CLINIC)).contains(empty);
        assertThat(jdbc.queryForObject("""
                SELECT version FROM payments.clinic_pey_credentials
                WHERE clinic_id = ? AND api_key_enc IS NULL
                    AND webhook_secret_enc IS NULL AND api_key_fingerprint IS NULL
                """, Long.class, CLINIC)).isEqualTo(1L);
        repository.save(new PeyCredentials(OTHER_CLINIC, API_KEY, null, OTHER_WEBHOOK_KEY, null, null), USER);
        assertThat(repository.findByClinic(OTHER_CLINIC)).isPresent();
    }

    @Test
    void findsByExactWebhookKey() {
        PeyCredentials credentials = PeyCredentials.empty(CLINIC, WEBHOOK_KEY);
        repository.save(credentials, USER);

        assertThat(repository.findByWebhookKey(WEBHOOK_KEY)).contains(credentials);
        assertThat(repository.findByWebhookKey(WEBHOOK_KEY.toUpperCase(Locale.ROOT))).isEmpty();
        assertThat(repository.findByWebhookKey(WEBHOOK_KEY + " ")).isEmpty();
        assertThat(repository.findByWebhookKey(OTHER_WEBHOOK_KEY)).isEmpty();
    }

    @Test
    void recordingASecondWebhookVerificationKeepsTheFirstInstant() {
        repository.save(PeyCredentials.empty(CLINIC, WEBHOOK_KEY), USER);
        repository.markWebhookVerified(CLINIC, VERIFIED);

        repository.markWebhookVerified(CLINIC, VERIFIED.plusSeconds(60));

        assertThat(repository.findByClinic(CLINIC).orElseThrow().webhookVerifiedAt()).isEqualTo(VERIFIED);
        assertThat(jdbc.queryForObject("""
                SELECT version FROM payments.clinic_pey_credentials WHERE clinic_id = ?
                """, Long.class, CLINIC)).isEqualTo(1L);
    }

    @Test
    void recordsConnectionVerificationAndIgnoresMissingClinics() {
        repository.save(PeyCredentials.empty(CLINIC, WEBHOOK_KEY), USER);
        repository.markConnectionVerified(CLINIC, VERIFIED);

        assertThat(repository.findByClinic(CLINIC).orElseThrow().connectionVerifiedAt()).isEqualTo(VERIFIED);
        assertDoesNotThrow(() -> repository.markConnectionVerified(OTHER_CLINIC, VERIFIED));
        assertThat(repository.findByClinic(OTHER_CLINIC)).isEqualTo(Optional.empty());
    }

    private static void assertCiphertext(String ciphertext, String plaintext) {
        assertTrue(ciphertext != null && ciphertext.startsWith(FieldCipher.PREFIX_V2)
                && !ciphertext.contains(plaintext), "El valor persistido debe estar cifrado con GCM V2");
    }
}
