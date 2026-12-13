package com.jclinical.payments.domain.webhook;

import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import com.jclinical.payments.domain.account.PeyCredentials;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Recepción del webhook público de Pey (CLINYA-60, B7). Hace lo mínimo para responder rápido:
 * verifica firma y frescura, lee los campos mínimos y guarda el cuerpo crudo en la bandeja de
 * entrada. No toca intents ni publica eventos: de eso se encargan B8 y B14 leyendo la bandeja.
 */
public final class PeyWebhookService {

    private static final System.Logger LOG = System.getLogger(PeyWebhookService.class.getName());

    private final ClinicPeyCredentialsPort credentials;
    private final Optional<StandardWebhookSignature> legacySignature;
    private final long toleranceSeconds;
    private final PeyWebhookPayloadReader reader;
    private final PeyWebhookInboxPort inbox;
    private final Clock clock;

    /**
     * @param legacySignature vacío si la ruta global está deshabilitada
     * @param toleranceSeconds diferencia máxima en segundos entre el reloj UTC y la fecha firmada
     */
    public PeyWebhookService(ClinicPeyCredentialsPort credentials, Optional<StandardWebhookSignature> legacySignature,
                             long toleranceSeconds, PeyWebhookPayloadReader reader, PeyWebhookInboxPort inbox,
                             Clock clock) {
        if (toleranceSeconds <= 0) {
            throw new IllegalArgumentException("La tolerancia del webhook debe ser positiva");
        }
        this.credentials = Objects.requireNonNull(credentials);
        this.legacySignature = Objects.requireNonNull(legacySignature);
        this.toleranceSeconds = toleranceSeconds;
        this.reader = Objects.requireNonNull(reader);
        this.inbox = Objects.requireNonNull(inbox);
        this.clock = Objects.requireNonNull(clock);
    }

    /**
     * Verifica con el secreto de la clínica identificada por {@code webhookKey}. La bandeja deduplica los avisos.
     * Al aceptar, se intenta registrar la primera verificación en UTC.
     *
     * @param webhookTimestamp fecha firmada de envío en segundos desde el epoch UTC
     * @param rawBody bytes originales del aviso
     */
    public WebhookOutcome receive(String webhookKey, String webhookId, String webhookTimestamp,
                                  String signatureHeader, byte[] rawBody) {
        Optional<PeyCredentials> found = credentials.findByWebhookKey(webhookKey);
        if (found.isEmpty()) {
            return WebhookOutcome.UNKNOWN_KEY;
        }
        PeyCredentials clinic = found.get();
        if (!clinic.hasWebhookSecret()) {
            return WebhookOutcome.NOT_CONFIGURED;
        }
        Instant now = clock.instant();
        StandardWebhookSignature signature = new StandardWebhookSignature(clinic.webhookSecret(), toleranceSeconds);
        WebhookOutcome outcome = receiveSigned(signature, clinic.clinicId(), webhookId, webhookTimestamp,
                signatureHeader, rawBody, now);
        if (outcome.accepted()) {
            try {
                credentials.markWebhookVerified(clinic.clinicId(), now);
            } catch (RuntimeException failure) {
                LOG.log(System.Logger.Level.WARNING, "No se pudo registrar la verificación del webhook de Pey");
            }
        }
        return outcome;
    }

    /**
     * Recibe un aviso con el secreto global y lo guarda sin clínica. La bandeja deduplica los avisos.
     *
     * @param webhookTimestamp fecha firmada de envío en segundos desde el epoch UTC
     * @deprecated Usar la ruta por clínica con su propia clave de URL.
     */
    @Deprecated
    public WebhookOutcome receive(String webhookId, String webhookTimestamp, String signatureHeader, byte[] rawBody) {
        if (legacySignature.isEmpty()) {
            return WebhookOutcome.NOT_CONFIGURED;
        }
        return receiveSigned(legacySignature.get(), null, webhookId, webhookTimestamp, signatureHeader, rawBody,
                clock.instant());
    }

    private WebhookOutcome receiveSigned(StandardWebhookSignature signature, UUID clinicId, String webhookId,
                                         String webhookTimestamp, String signatureHeader, byte[] rawBody, Instant now) {
        SignatureCheck check = signature.verify(webhookId, webhookTimestamp, signatureHeader, rawBody, now);
        switch (check) {
            case MISSING_HEADERS:
                return WebhookOutcome.REJECTED_MISSING_HEADERS;
            case STALE_TIMESTAMP:
                return WebhookOutcome.REJECTED_STALE;
            case BAD_SIGNATURE:
                return WebhookOutcome.REJECTED_SIGNATURE;
            case VALID:
            default:
                break;
        }

        if (containsNul(rawBody)) {
            return WebhookOutcome.REJECTED_INVALID_PAYLOAD;
        }

        String body = new String(rawBody, StandardCharsets.UTF_8);
        Optional<PeyWebhookFields> fields = reader.read(body);
        boolean parsed = fields.map(PeyWebhookFields::complete).orElse(false);
        PeyWebhookFields read = fields.orElse(new PeyWebhookFields(null, null, null, null, null, null));
        InboxEntry entry = new InboxEntry(
                webhookId.strip(),
                Instant.ofEpochSecond(Long.parseLong(webhookTimestamp.strip())),
                read.eventType(),
                read.transactionId(),
                read.chargeId(),
                read.paidAmountCents(),
                body,
                parsed,
                now,
                read.intentRef(),
                read.paidAt(),
                clinicId);

        InboxResult result = inbox.store(entry);
        if (result == InboxResult.REPLAY) {
            return WebhookOutcome.ACCEPTED_REPLAY;
        }
        if (result == InboxResult.DUPLICATE_TRANSACTION) {
            return WebhookOutcome.ACCEPTED_DUPLICATE;
        }
        return parsed ? WebhookOutcome.ACCEPTED : WebhookOutcome.ACCEPTED_UNPARSEABLE;
    }

    private static boolean containsNul(byte[] rawBody) {
        for (byte value : rawBody) {
            if (value == 0) {
                return true;
            }
        }
        return false;
    }
}
