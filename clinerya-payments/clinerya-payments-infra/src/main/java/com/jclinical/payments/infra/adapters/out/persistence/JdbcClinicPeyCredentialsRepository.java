package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.core.security.crypto.FieldCipher;
import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import com.jclinical.payments.domain.account.DuplicatePeyApiKeyException;
import com.jclinical.payments.domain.account.PeyCredentials;
import com.jclinical.payments.domain.secret.PeyApiKey;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/** Almacén JDBC de credenciales cifradas de Pey. Los instantes se leen y escriben en UTC. */
public class JdbcClinicPeyCredentialsRepository implements ClinicPeyCredentialsPort {

    private static final String FINGERPRINT_INDEX = "ux_clinic_pey_credentials_fingerprint";
    private static final String UNIQUE_VIOLATION = "23505";

    private static final String SELECT = """
            SELECT clinic_id, api_key_enc, webhook_secret_enc, webhook_key,
                   connection_verified_at, webhook_verified_at
            FROM payments.clinic_pey_credentials
            """;

    private static final String UPSERT = """
            INSERT INTO payments.clinic_pey_credentials
                (clinic_id, api_key_enc, webhook_secret_enc, webhook_key, api_key_fingerprint,
                 connection_verified_at, webhook_verified_at, updated_by)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (clinic_id) DO UPDATE SET
                api_key_enc = EXCLUDED.api_key_enc,
                webhook_secret_enc = EXCLUDED.webhook_secret_enc,
                webhook_key = EXCLUDED.webhook_key,
                api_key_fingerprint = EXCLUDED.api_key_fingerprint,
                connection_verified_at = EXCLUDED.connection_verified_at,
                webhook_verified_at = EXCLUDED.webhook_verified_at,
                updated_by = EXCLUDED.updated_by,
                updated_at = now(),
                version = payments.clinic_pey_credentials.version + 1
            """;

    private static final String MARK_CONNECTION_VERIFIED = """
            UPDATE payments.clinic_pey_credentials
            SET connection_verified_at = ?, updated_at = now(), version = version + 1
            WHERE clinic_id = ?
            """;

    private static final String MARK_WEBHOOK_VERIFIED = """
            UPDATE payments.clinic_pey_credentials
            SET webhook_verified_at = ?, updated_at = now(), version = version + 1
            WHERE clinic_id = ? AND webhook_verified_at IS NULL
            """;

    private final JdbcTemplate jdbc;
    private final FieldCipher cipher;

    /** Usa el cifrador de Payments para los dos secretos de cada clínica. */
    public JdbcClinicPeyCredentialsRepository(JdbcTemplate jdbc, FieldCipher cipher) {
        this.jdbc = jdbc;
        this.cipher = cipher;
    }

    /** {@inheritDoc} */
    @Override
    public Optional<PeyCredentials> findByClinic(UUID clinicId) {
        return findOne(SELECT + "WHERE clinic_id = ?", clinicId);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<PeyCredentials> findByWebhookKey(String webhookKey) {
        return findOne(SELECT + "WHERE webhook_key = ?", webhookKey);
    }

    private Optional<PeyCredentials> findOne(String sql, Object key) {
        // Enlazar directamente evita que el TRACE de JdbcTemplate registre la clave de URL.
        return jdbc.query(sql, statement -> statement.setObject(1, key), (row, number) -> map(row))
                .stream().findFirst();
    }

    /**
     * {@inheritDoc}
     *
     * <p>El reemplazo conserva una sola fila por clínica e incrementa su versión en cada actualización.
     * Una API key ausente elimina también su huella. Los instantes se guardan en UTC.
     */
    @Override
    public void save(PeyCredentials credentials, UUID updatedBy) {
        String apiKey = credentials.hasApiKey() ? credentials.apiKey().reveal() : null;
        String encryptedApiKey = cipher.encrypt(apiKey);
        String encryptedWebhookSecret = cipher.encrypt(credentials.webhookSecret());
        String fingerprint = apiKey == null ? null : fingerprint(apiKey);

        try {
            jdbc.update(UPSERT, statement -> {
                statement.setObject(1, credentials.clinicId());
                statement.setString(2, encryptedApiKey);
                statement.setString(3, encryptedWebhookSecret);
                statement.setString(4, credentials.webhookKey());
                statement.setString(5, fingerprint);
                statement.setObject(6, utc(credentials.connectionVerifiedAt()));
                statement.setObject(7, utc(credentials.webhookVerifiedAt()));
                statement.setObject(8, updatedBy);
            });
        } catch (DataIntegrityViolationException failure) {
            throw translateViolation(failure);
        }
    }

    /** {@inheritDoc} */
    @Override
    public void markConnectionVerified(UUID clinicId, Instant at) {
        jdbc.update(MARK_CONNECTION_VERIFIED, at.atOffset(ZoneOffset.UTC), clinicId);
    }

    /** {@inheritDoc} Las llamadas posteriores a la primera son idempotentes. */
    @Override
    public void markWebhookVerified(UUID clinicId, Instant at) {
        jdbc.update(MARK_WEBHOOK_VERIFIED, at.atOffset(ZoneOffset.UTC), clinicId);
    }

    private PeyCredentials map(ResultSet row) throws SQLException {
        String apiKey = cipher.decrypt(row.getString("api_key_enc"));
        return new PeyCredentials(row.getObject("clinic_id", UUID.class),
                apiKey == null ? null : PeyApiKey.of(apiKey),
                cipher.decrypt(row.getString("webhook_secret_enc")),
                row.getString("webhook_key"),
                toInstant(row.getObject("connection_verified_at", OffsetDateTime.class)),
                toInstant(row.getObject("webhook_verified_at", OffsetDateTime.class)));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static Instant toInstant(OffsetDateTime timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static String fingerprint(String apiKey) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(apiKey.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no está disponible", e);
        }
    }

    private static RuntimeException translateViolation(DataIntegrityViolationException failure) {
        if (!(failure.getMostSpecificCause() instanceof SQLException sqlFailure)) {
            return failure;
        }
        String state = sqlFailure.getSQLState();
        String message = sqlFailure.getMessage();
        // La cabecera de PostgreSQL identifica el índice. El detalle puede incluir valores de la fila.
        if (UNIQUE_VIOLATION.equals(state) && message != null
                && message.lines().findFirst().orElse("").contains(FINGERPRINT_INDEX)) {
            return new DuplicatePeyApiKeyException();
        }
        String safeMessage = "No se pudieron guardar las credenciales de Pey (SQLSTATE " + state + ")";
        return failure instanceof DuplicateKeyException
                ? new DuplicateKeyException(safeMessage)
                : new DataIntegrityViolationException(safeMessage);
    }
}
