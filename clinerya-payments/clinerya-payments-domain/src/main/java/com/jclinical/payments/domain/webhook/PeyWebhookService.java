package com.jclinical.payments.domain.webhook;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Recepción del webhook público de Pey (CLINYA-60, B7). Hace lo mínimo para responder rápido:
 * verifica firma y frescura, lee los campos mínimos y guarda el cuerpo crudo en la bandeja de
 * entrada. No toca intents ni publica eventos: de eso se encargan B8 y B14 leyendo la bandeja.
 */
public final class PeyWebhookService {

    private final Optional<StandardWebhookSignature> signature;
    private final PeyWebhookPayloadReader reader;
    private final PeyWebhookInboxPort inbox;
    private final Clock clock;

    /**
     * @param signature vacío si el secreto no está configurado: entonces se rechaza todo.
     */
    public PeyWebhookService(Optional<StandardWebhookSignature> signature, PeyWebhookPayloadReader reader,
                             PeyWebhookInboxPort inbox, Clock clock) {
        this.signature = Objects.requireNonNull(signature);
        this.reader = Objects.requireNonNull(reader);
        this.inbox = Objects.requireNonNull(inbox);
        this.clock = Objects.requireNonNull(clock);
    }

    public WebhookOutcome receive(String webhookId, String webhookTimestamp, String signatureHeader, byte[] rawBody) {
        if (signature.isEmpty()) {
            return WebhookOutcome.NOT_CONFIGURED;
        }
        Instant now = clock.instant();
        SignatureCheck check = signature.get().verify(webhookId, webhookTimestamp, signatureHeader, rawBody, now);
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
                read.paidAt());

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
