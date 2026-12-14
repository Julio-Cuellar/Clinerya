package com.jclinical.payments.domain.settings;

import com.jclinical.payments.domain.policy.DepositMode;
import java.util.UUID;

/** Configura la política de anticipo de una clínica. */
public interface ManageDepositPolicyUseCase {
    DepositPolicyView getDepositPolicy(UUID actingUserId, UUID clinicId);
    DepositPolicyView saveDepositPolicy(UUID actingUserId, UUID clinicId, DepositPolicyCommand command);

    record DepositPolicyCommand(boolean enabled, DepositMode mode, Long fixedAmountCents,
                                Integer percentBasisPoints, long qrTtlSeconds) {}
}
