package com.jclinical.payments.domain.digital;

/** Error de negocio de acciones digitales; {@code reason} es un código cerrado para el contrato REST. */
public final class DigitalPaymentActionException extends RuntimeException {
    public enum Category { BAD_REQUEST, FORBIDDEN, NOT_FOUND, CONFLICT, RATE_LIMITED }
    private final String reason;
    private final Category category;
    private final long retryAfterSeconds;

    public DigitalPaymentActionException(String reason, Category category) { this(reason, category, 0); }
    public DigitalPaymentActionException(String reason, Category category, long retryAfterSeconds) {
        super(reason);
        this.reason = reason;
        this.category = category;
        this.retryAfterSeconds = retryAfterSeconds;
    }
    public String reason() { return reason; }
    public Category category() { return category; }
    public long retryAfterSeconds() { return retryAfterSeconds; }
}
