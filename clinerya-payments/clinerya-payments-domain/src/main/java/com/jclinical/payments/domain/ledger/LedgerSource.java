package com.jclinical.payments.domain.ledger;

/** Origen del registro en el ledger (auditoría). */
public enum LedgerSource {
    /** Webhook de Pey procesado en línea. */
    WEBHOOK,
    /** Backfill de la migración M-casos desde las columnas de {@code payment_intents}. */
    BACKFILL_INTENT,
    /** Reproceso de la bandeja M3. */
    REPROCESS_INBOX
}
