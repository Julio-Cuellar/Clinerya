package com.jclinical.payments.domain.policy;

import com.jclinical.payments.domain.account.ClinicPeyAccount;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.account.PeyAccountNotConfiguredException;

import java.util.Objects;
import java.util.UUID;

/**
 * Cotiza el anticipo de una clínica desde su política y valida la vigencia del QR (B2, CLINYA-56).
 * Sin Spring ni estado: lee por puertos y no escribe nada al cotizar.
 */
public class DepositPolicyService {

    private static final long BASIS_POINTS_DIVISOR = 10_000L;
    private static final long HALF = BASIS_POINTS_DIVISOR / 2;

    private final DepositPolicyPort policies;
    private final ClinicPeyAccountPort accounts;
    private final DepositLimits limits;

    public DepositPolicyService(DepositPolicyPort policies, ClinicPeyAccountPort accounts, DepositLimits limits) {
        this.policies = Objects.requireNonNull(policies, "policies");
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    /**
     * Calcula el anticipo que exige la clínica para un servicio. Unidades: centavos enteros (I1);
     * no usa fechas ni zona horaria. No es idempotente por llave porque no escribe: con la misma
     * política y total devuelve siempre lo mismo. Efectos: ninguno (solo lectura).
     *
     * <ul>
     *   <li>Sin política, política desactivada o anticipo de 0 centavos: {@link DepositQuote.Decision#NOT_REQUIRED}
     *       (no necesita cuenta de Pey).</li>
     *   <li>{@code FIXED}: el monto fijo, acotado al total del servicio.</li>
     *   <li>{@code PERCENT}: {@code total × puntos base / 10 000} redondeado a la mitad hacia arriba al centavo.</li>
     *   <li>Política activa pero sin cuenta de Pey activa: {@link PeyAccountNotConfiguredException}.</li>
     *   <li>{@code qrTtl} guardado mayor que el máximo vigente de Pey: {@link QrTtlOutOfRangeException}
     *       (fail-closed: no se emite con una vigencia que Pey no admite).</li>
     *   <li>Monto mayor que el límite CoDi: {@link DepositQuote.Decision#EXCEEDS_CODI_LIMIT}; quien llama
     *       define la alternativa (Q-L3), no se emite cobro.</li>
     * </ul>
     *
     * @param clinicId          clínica
     * @param serviceTotalCents total del servicio en centavos (&ge; 0); lo aporta el catálogo, nunca el LLM
     * @throws IllegalArgumentException si el total es negativo o tan grande que el cálculo desbordaría
     */
    public DepositQuote quoteDeposit(UUID clinicId, long serviceTotalCents) {
        Objects.requireNonNull(clinicId, "La clínica es obligatoria");
        if (serviceTotalCents < 0) {
            throw new IllegalArgumentException("El total del servicio no puede ser negativo");
        }
        DepositPolicy policy = policies.findByClinic(clinicId).orElse(null);
        if (policy == null || !policy.enabled()) {
            return DepositQuote.notRequired();
        }
        long amount = amountFor(policy, serviceTotalCents);
        if (amount <= 0) {
            return DepositQuote.notRequired();
        }
        ClinicPeyAccount account = accounts.findByClinic(clinicId).orElse(null);
        if (account == null || !account.active()) {
            throw new PeyAccountNotConfiguredException(clinicId);
        }
        requireQrTtlWithinPeyMaximum(policy);
        if (amount > limits.maxChargeCents()) {
            return DepositQuote.exceedsCodiLimit(amount, policy.qrTtl());
        }
        return DepositQuote.required(amount, policy.qrTtl());
    }

    /**
     * Guarda la política de una clínica tras validar que su {@code qrTtl} no excede la vigencia
     * máxima de Pey (incluso si la política está desactivada, para que reactivarla no falle). Idempotente:
     * guardar la misma política dos veces deja el mismo estado. Efecto: escribe una fila en
     * {@code payments.deposit_policies}.
     *
     * @throws QrTtlOutOfRangeException si {@code qrTtl} supera el máximo; no se guarda nada
     */
    public void configure(DepositPolicy policy) {
        Objects.requireNonNull(policy, "La política es obligatoria");
        requireQrTtlWithinPeyMaximum(policy);
        policies.save(policy);
    }

    private void requireQrTtlWithinPeyMaximum(DepositPolicy policy) {
        if (policy.qrTtl().compareTo(limits.maxQrTtl()) > 0) {
            throw new QrTtlOutOfRangeException(policy.qrTtl(), limits.maxQrTtl());
        }
    }

    private static long amountFor(DepositPolicy policy, long totalCents) {
        return switch (policy.mode()) {
            case FIXED -> Math.min(policy.fixedAmountCents(), totalCents);
            case PERCENT -> percentOf(totalCents, policy.percentBasisPoints());
        };
    }

    private static long percentOf(long totalCents, int basisPoints) {
        if (totalCents > (Long.MAX_VALUE - HALF) / BASIS_POINTS_DIVISOR) {
            throw new IllegalArgumentException("El total del servicio excede el rango admitido");
        }
        // Mitad hacia arriba al centavo, solo con enteros.
        return (totalCents * basisPoints + HALF) / BASIS_POINTS_DIVISOR;
    }
}
