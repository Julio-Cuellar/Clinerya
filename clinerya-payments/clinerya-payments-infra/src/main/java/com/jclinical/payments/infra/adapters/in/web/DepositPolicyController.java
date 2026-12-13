package com.jclinical.payments.infra.adapters.in.web;

import com.jclinical.payments.domain.policy.DepositMode;
import com.jclinical.payments.domain.settings.DepositPolicyView;
import com.jclinical.payments.domain.settings.ManageDepositPolicyUseCase;
import com.jclinical.payments.domain.settings.ManageDepositPolicyUseCase.DepositPolicyCommand;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import java.security.Principal;
import java.util.UUID;

/** API de anticipo de la clínica; montos en centavos y QR en segundos. */
@RestController
@RequestMapping("/api/v1/clinics/{clinicId}/payments/settings/deposit-policy")
public class DepositPolicyController {
    private final ManageDepositPolicyUseCase policies;
    private final PeySettingsController.ActingUserResolver users;
    public DepositPolicyController(ManageDepositPolicyUseCase policies, PeySettingsController.ActingUserResolver users) {
        this.policies = policies; this.users = users;
    }
    @GetMapping public DepositPolicyResponse get(@PathVariable UUID clinicId, Principal principal) {
        return new DepositPolicyResponse(policies.getDepositPolicy(users.resolve(principal), clinicId));
    }
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public DepositPolicyResponse save(@PathVariable UUID clinicId, Principal principal, @RequestBody DepositPolicyRequest body) {
        if (body == null || body.mode() == null || body.qrTtlSeconds() == null)
            throw new IllegalArgumentException("Completa el modo y la vigencia del QR.");
        return new DepositPolicyResponse(policies.saveDepositPolicy(users.resolve(principal), clinicId,
                new DepositPolicyCommand(body.enabled(), body.mode(), body.fixedAmountCents(), body.percentBasisPoints(), body.qrTtlSeconds())));
    }
    public record DepositPolicyRequest(boolean enabled, DepositMode mode, Long fixedAmountCents,
                                       Integer percentBasisPoints, Long qrTtlSeconds) {}
    public record DepositPolicyResponse(boolean enabled, DepositMode mode, Long fixedAmountCents,
            Integer percentBasisPoints, long qrTtlSeconds, long maxFixedAmountCents,
            long minQrTtlSeconds, long maxQrTtlSeconds) {
        DepositPolicyResponse(DepositPolicyView v) {
            this(v.enabled(), v.mode(), v.fixedAmountCents(), v.percentBasisPoints(), v.qrTtlSeconds(),
                    v.maxFixedAmountCents(), v.minQrTtlSeconds(), v.maxQrTtlSeconds());
        }
    }
}
