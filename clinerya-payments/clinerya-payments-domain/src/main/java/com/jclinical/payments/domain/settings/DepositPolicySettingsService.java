package com.jclinical.payments.domain.settings;

import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.policy.DepositLimits;
import com.jclinical.payments.domain.policy.DepositMode;
import com.jclinical.payments.domain.policy.DepositPolicy;
import com.jclinical.payments.domain.policy.DepositPolicyPort;
import com.jclinical.payments.domain.policy.DepositPolicyService;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

/** Caso de uso por clínica. Valida política con el servicio de dominio existente. */
public final class DepositPolicySettingsService implements ManageDepositPolicyUseCase {
    private static final long MIN_QR_TTL_SECONDS = 360;
    private static final long DEFAULT_QR_TTL_SECONDS = 900;
    private final DepositPolicyPort policies;
    private final ClinicPeyAccountPort accounts;
    private final DepositPolicyService domain;
    private final DepositLimits limits;
    private final PeySettingsPermissionPort permissions;
    private final PeySettingsAuditPort audit;
    private final Clock clock;

    public DepositPolicySettingsService(DepositPolicyPort policies, ClinicPeyAccountPort accounts,
            DepositPolicyService domain, DepositLimits limits, PeySettingsPermissionPort permissions,
            PeySettingsAuditPort audit, Clock clock) {
        this.policies = policies; this.accounts = accounts; this.domain = domain; this.limits = limits;
        this.permissions = permissions; this.audit = audit; this.clock = clock;
    }

    @Override public DepositPolicyView getDepositPolicy(UUID userId, UUID clinicId) {
        requireManage(userId, clinicId);
        DepositPolicy p = policies.findByClinic(clinicId).orElse(null);
        return p == null ? new DepositPolicyView(false, DepositMode.FIXED, null, null, DEFAULT_QR_TTL_SECONDS,
                limits.maxChargeCents(), MIN_QR_TTL_SECONDS, limits.maxQrTtl().toSeconds()) : view(p);
    }

    @Override public DepositPolicyView saveDepositPolicy(UUID userId, UUID clinicId, DepositPolicyCommand command) {
        requireManage(userId, clinicId);
        if (command == null) throw new IllegalArgumentException("La política de anticipo es obligatoria.");
        if (command.qrTtlSeconds() < MIN_QR_TTL_SECONDS || command.qrTtlSeconds() > limits.maxQrTtl().toSeconds())
            throw new IllegalArgumentException("La vigencia del QR debe estar entre 360 segundos y el máximo permitido por Pey.");
        DepositPolicy policy;
        if (command.mode() == DepositMode.FIXED) {
            Long amount = command.fixedAmountCents();
            if (amount == null || amount <= 0 || amount > limits.maxChargeCents())
                throw new IllegalArgumentException("El monto fijo debe ser mayor a $0 y no superar el límite CoDi.");
            policy = DepositPolicy.fixed(clinicId, command.enabled(), amount, Duration.ofSeconds(command.qrTtlSeconds()));
        } else if (command.mode() == DepositMode.PERCENT) {
            Integer points = command.percentBasisPoints();
            if (points == null || points < 1 || points > DepositPolicy.MAX_BASIS_POINTS)
                throw new IllegalArgumentException("El porcentaje debe estar entre 0.01 % y 100 %.");
            policy = DepositPolicy.percent(clinicId, command.enabled(), points, Duration.ofSeconds(command.qrTtlSeconds()));
        } else throw new IllegalArgumentException("Selecciona un modo de anticipo válido.");
        if (policy.enabled() && accounts.findByClinic(clinicId).filter(a -> a.active()).isEmpty())
            throw new IllegalArgumentException("Primero guarda la cuenta bancaria CoDi de la clínica.");
        domain.configure(policy);
        audit.record(clinicId, userId, PeySettingsAuditPort.Action.ACCOUNT_UPDATED, clock.instant());
        return view(policy);
    }

    private void requireManage(UUID userId, UUID clinicId) {
        if (userId == null || !permissions.canManageIntegrations(userId, clinicId))
            throw new ClinicAccessDeniedException("Solo quien administra las integraciones puede configurar anticipos.");
    }
    private DepositPolicyView view(DepositPolicy p) {
        return new DepositPolicyView(p.enabled(), p.mode(), p.fixedAmountCents(), p.percentBasisPoints(), p.qrTtl().toSeconds(),
                limits.maxChargeCents(), MIN_QR_TTL_SECONDS, limits.maxQrTtl().toSeconds());
    }
}
