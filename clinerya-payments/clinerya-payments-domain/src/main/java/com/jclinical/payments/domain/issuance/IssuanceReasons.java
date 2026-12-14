package com.jclinical.payments.domain.issuance;

/**
 * Motivos normalizados de {@code failure_reason} y de los eventos {@code failed}/{@code suspended}. Son codigos, sin
 * datos personales (I9).
 */
public final class IssuanceReasons {

    public static final String RISK_BLOCKED = "RISK_BLOCKED";
    public static final String RISK_REVIEW = "RISK_REVIEW";
    public static final String ANTIFRAUD_ERROR = "ANTIFRAUD_ERROR";
    public static final String PEY_ACCOUNT_NOT_CONFIGURED = "PEY_ACCOUNT_NOT_CONFIGURED";
    public static final String DEPOSIT_POLICY_MISSING = "DEPOSIT_POLICY_MISSING";
    public static final String AMOUNT_EXCEEDS_LIMIT = "AMOUNT_EXCEEDS_LIMIT";
    public static final String PUSH_PHONE_MISSING = "PUSH_PHONE_MISSING";
    public static final String HOLD_EXPIRED = "HOLD_EXPIRED";
    public static final String HOLD_UNAVAILABLE = "HOLD_UNAVAILABLE";
    public static final String HOLD_RENEWAL_ERROR = "HOLD_RENEWAL_ERROR";
    public static final String HOLD_TOO_SHORT = "HOLD_TOO_SHORT";
    public static final String INVALID_CHARGE_REQUEST = "INVALID_CHARGE_REQUEST";
    public static final String PEY_REJECTED = "PEY_REJECTED";
    public static final String PEY_UNKNOWN = "PEY_UNKNOWN";
    public static final String CHARGE_EXCEEDS_HOLD = "CHARGE_EXCEEDS_HOLD";
    public static final String LIVE_INTENT_EXISTS = "LIVE_INTENT_EXISTS";
    public static final String ATTEMPT_ALREADY_EXISTS = "ATTEMPT_ALREADY_EXISTS";
    public static final String INTENT_ID_IN_USE = "INTENT_ID_IN_USE";
    public static final String ACCEPTANCE_DEADLINE_EXPIRED = "ACCEPTANCE_DEADLINE_EXPIRED";

    private IssuanceReasons() {
    }
}
