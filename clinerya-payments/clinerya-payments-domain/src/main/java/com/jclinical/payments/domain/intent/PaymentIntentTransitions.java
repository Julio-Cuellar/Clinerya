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
 * <p>Interpretación literal de la fila «cualquier estado vivo → REVIEW_REQUIRED»: se admite desde
 * todo estado vivo distinto de {@code REVIEW_REQUIRED}.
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
        allow(table, ASSESSING, ISSUING, ISSUE_FAILED);
        // ISSUING -> CANCELLED: Pey creó un cargo que no sirve (su vigencia excede el hold renovado).
        allow(table, ISSUING, ISSUED, ISSUE_FAILED, UNKNOWN, CANCELLED);
        allow(table, ISSUED, RISK_PENDING, EXPIRED, CANCELLED);
        allow(table, UNKNOWN, ISSUED, ISSUE_FAILED, REVIEW_REQUIRED, RISK_PENDING);
        allow(table, RISK_PENDING, PAID, REVIEW_REQUIRED);
        // REVIEW_REQUIRED -> PAID es el override D5, solo con pago ya liquidado y registrado.
        allow(table, REVIEW_REQUIRED, PAID, CLOSED);
        allow(table, EXPIRED, CLOSED, REVIEW_REQUIRED, RISK_PENDING);
        allow(table, CANCELLED, CLOSED, REVIEW_REQUIRED);
        // «Cualquier estado vivo → REVIEW_REQUIRED»: SLOT_LOST, AMOUNT_MISMATCH, DUPLICATE.
        for (PaymentIntentStatus status : PaymentIntentStatus.values()) {
            if (status.isLive() && status != REVIEW_REQUIRED) {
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
     * @throws IllegalPaymentIntentTransitionException si §4 no permite la transición
     */
    public static void requireAllowed(PaymentIntentStatus from, PaymentIntentStatus to) {
        if (!isAllowed(from, to)) {
            throw new IllegalPaymentIntentTransitionException(from, to);
        }
    }
}
