package com.jclinical.payments.domain.intent;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.jclinical.payments.domain.intent.PaymentIntentStatus.*;

/**
 * Tabla de transiciones legales del {@code PaymentIntent} (plan CLINYA-2 v4.19, §4). Solo describe
 * qué pares (desde, hacia) existen: no ejecuta nada ni toca la base. Quien aplique una transición
 * debe hacerlo con compare-and-set ({@code UPDATE … SET status = :nuevo WHERE id = :id AND status =
 * :esperado}, verificando filas afectadas; invariante I3) y puede usar esta clase para rechazar
 * antes los pares imposibles.
 *
 * <p>No son transiciones y por eso no figuran aquí: la creación ({@link #INITIAL_STATUS}), los
 * pagos que llegan sobre {@code CANCELLED}, {@code ISSUE_FAILED} o {@code CLOSED} (solo se registran
 * en el ledger) y el webhook recibido mientras el intent está en {@code ISSUING}.
 *
 * <p>Fila «cualquier estado vivo → REVIEW_REQUIRED» (decisión de B14, que resuelve la duda de la
 * ola 1): se admite desde todo estado vivo distinto de {@code REVIEW_REQUIRED} en el que ya puede
 * existir un pago, es decir, no desde {@code ASSESSING} ni {@code ISSUING}. Además,
 * {@link #isReviewAllowed} añade la regla por motivo: {@code PAID → REVIEW_REQUIRED} solo ante
 * {@link ReviewTrigger#SLOT_LOST} y un segundo pago nunca cambia el estado.
 */
public final class PaymentIntentTransitions {

    /** Estado con el que nace todo intent ({@code request.resolved} con anticipo). */
    public static final PaymentIntentStatus INITIAL_STATUS = ASSESSING;

    private static final Map<PaymentIntentStatus, Set<PaymentIntentStatus>> ALLOWED = build();

    private PaymentIntentTransitions() {
    }

    private static Map<PaymentIntentStatus, Set<PaymentIntentStatus>> build() {
        Map<PaymentIntentStatus, Set<PaymentIntentStatus>> table = new EnumMap<>(PaymentIntentStatus.class);
        for (PaymentIntentStatus status : PaymentIntentStatus.values()) {
            table.put(status, EnumSet.noneOf(PaymentIntentStatus.class));
        }
        // H3: QUEUED es previo a ASSESSING; no hay ambiguedad de Pey antes de la barrera, asi que nunca va a UNKNOWN.
        allow(table, QUEUED, ASSESSING, ISSUE_FAILED);
        allow(table, ASSESSING, ISSUING, ISSUE_FAILED);
        // ISSUING -> CANCELLED: Pey creó un cargo que no sirve (su vigencia excede el hold renovado).
        // ASSESSING e ISSUING no pasan a REVIEW_REQUIRED: aún no hay un cobro que pagar y un webhook
        // recibido en ISSUING queda RECEIVED hasta ISSUED (F-04; ajuste de B14, ver isReviewAllowed).
        allow(table, ISSUING, ISSUED, ISSUE_FAILED, UNKNOWN, CANCELLED);
        allow(table, ISSUED, RISK_PENDING, EXPIRED, CANCELLED);
        allow(table, UNKNOWN, ISSUED, ISSUE_FAILED, REVIEW_REQUIRED, RISK_PENDING);
        allow(table, RISK_PENDING, PAID, REVIEW_REQUIRED);
        // REVIEW_REQUIRED -> PAID es el override D5, solo con pago ya liquidado y registrado.
        allow(table, REVIEW_REQUIRED, PAID, CLOSED);
        allow(table, EXPIRED, CLOSED, REVIEW_REQUIRED, RISK_PENDING);
        allow(table, CANCELLED, CLOSED, REVIEW_REQUIRED);
        // «Cualquier estado vivo con un pago posible → REVIEW_REQUIRED»: SLOT_LOST, AMOUNT_MISMATCH, pago tardío.
        for (PaymentIntentStatus status : PaymentIntentStatus.values()) {
            if (status.isLive() && status != REVIEW_REQUIRED && status != QUEUED && status != ASSESSING && status != ISSUING) {
                table.get(status).add(REVIEW_REQUIRED);
            }
        }
        return table;
    }

    private static void allow(Map<PaymentIntentStatus, Set<PaymentIntentStatus>> table,
                              PaymentIntentStatus from, PaymentIntentStatus... to) {
        for (PaymentIntentStatus target : to) {
            table.get(from).add(target);
        }
    }

    /**
     * @return {@code true} si §4 permite pasar de {@code from} a {@code to}. Un estado nunca pasa a
     *         sí mismo.
     */
    public static boolean isAllowed(PaymentIntentStatus from, PaymentIntentStatus to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        return ALLOWED.get(from).contains(to);
    }

    /** @return copia de los estados a los que se puede pasar desde {@code from} (vacía si es terminal). */
    public static Set<PaymentIntentStatus> allowedFrom(PaymentIntentStatus from) {
        Objects.requireNonNull(from, "from");
        return EnumSet.copyOf(ALLOWED.get(from));
    }

    /**
     * @return {@code true} si el intent puede pasar de {@code from} a {@code REVIEW_REQUIRED} por
     *         {@code trigger}: el par debe ser legal; un segundo pago ({@link
     *         ReviewTrigger#DUPLICATE_PAYMENT}) nunca; y desde {@code PAID} solo {@link
     *         ReviewTrigger#SLOT_LOST}.
     */
    public static boolean isReviewAllowed(PaymentIntentStatus from, ReviewTrigger trigger) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(trigger, "trigger");
        if (!isAllowed(from, REVIEW_REQUIRED) || trigger == ReviewTrigger.DUPLICATE_PAYMENT) {
            return false;
        }
        return from != PAID || trigger == ReviewTrigger.SLOT_LOST;
    }

    /**
     * @throws IllegalPaymentIntentTransitionException si {@link #isReviewAllowed} es falso
     */
    public static void requireReviewAllowed(PaymentIntentStatus from, ReviewTrigger trigger) {
        if (!isReviewAllowed(from, trigger)) {
            throw new IllegalPaymentIntentTransitionException(from, REVIEW_REQUIRED, trigger);
        }
    }

    /**
     * @throws IllegalPaymentIntentTransitionException si §4 no permite la transición
     */
    public static void requireAllowed(PaymentIntentStatus from, PaymentIntentStatus to) {
        if (!isAllowed(from, to)) {
            throw new IllegalPaymentIntentTransitionException(from, to);
        }
    }
}
