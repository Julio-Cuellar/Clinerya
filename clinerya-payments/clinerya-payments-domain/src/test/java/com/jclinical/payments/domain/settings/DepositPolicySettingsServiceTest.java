package com.jclinical.payments.domain.settings;

import com.jclinical.payments.domain.account.ClinicPeyAccount;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.policy.*;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DepositPolicySettingsServiceTest {
    private final UUID user = UUID.randomUUID(), clinic = UUID.randomUUID();
    private final Map<UUID, DepositPolicy> stored = new HashMap<>();
    private final List<PeySettingsAuditPort.Action> audited = new ArrayList<>();
    private boolean allowed = true, accountActive;
    private final DepositPolicyPort policies = new DepositPolicyPort() {
        public Optional<DepositPolicy> findByClinic(UUID id) { return Optional.ofNullable(stored.get(id)); }
        public void save(DepositPolicy p) { stored.put(p.clinicId(), p); }
    };
    private final ClinicPeyAccountPort accounts = new ClinicPeyAccountPort() {
        public Optional<ClinicPeyAccount> findByClinic(UUID id) {
            return accountActive ? Optional.of(new ClinicPeyAccount(id, null, UUID.randomUUID(), true)) : Optional.empty();
        }
        public void save(ClinicPeyAccount account) { accountActive = account.active(); }
    };
    private final DepositLimits limits = new DepositLimits(500_000, Duration.ofSeconds(1800));
    private final ManageDepositPolicyUseCase useCase = new DepositPolicySettingsService(policies, accounts,
            new DepositPolicyService(policies, accounts, limits), limits, (u,c) -> allowed,
            (c,u,a,t) -> audited.add(a), Clock.fixed(Instant.parse("2026-12-13T12:00:00Z"), ZoneOffset.UTC));

    @Test void absentPolicyUsesSafeDefaultsAndExposesLimits() {
        assertEquals(new DepositPolicyView(false, DepositMode.FIXED, null, null, 900, 500_000, 360, 1800),
                useCase.getDepositPolicy(user, clinic));
    }
    @Test void cannotEnableWithoutActiveClinicAccountButCanSaveDisabled() {
        var enabled = new ManageDepositPolicyUseCase.DepositPolicyCommand(true, DepositMode.FIXED, 15_050L, null, 900);
        assertEquals("Primero guarda la cuenta bancaria CoDi de la clínica.",
                assertThrows(IllegalArgumentException.class, () -> useCase.saveDepositPolicy(user, clinic, enabled)).getMessage());
        var disabled = new ManageDepositPolicyUseCase.DepositPolicyCommand(false, DepositMode.FIXED, 15_050L, null, 900);
        assertFalse(useCase.saveDepositPolicy(user, clinic, disabled).enabled());
        assertEquals(1, audited.size());
    }
    @Test void validatesFixedPercentAndQrBoundsAndAuditsConfiguredValues() {
        accountActive = true;
        assertThrows(IllegalArgumentException.class, () -> useCase.saveDepositPolicy(user, clinic,
                new ManageDepositPolicyUseCase.DepositPolicyCommand(true, DepositMode.FIXED, 500_001L, null, 900)));
        assertThrows(IllegalArgumentException.class, () -> useCase.saveDepositPolicy(user, clinic,
                new ManageDepositPolicyUseCase.DepositPolicyCommand(true, DepositMode.PERCENT, null, 10_001, 900)));
        assertThrows(IllegalArgumentException.class, () -> useCase.saveDepositPolicy(user, clinic,
                new ManageDepositPolicyUseCase.DepositPolicyCommand(true, DepositMode.PERCENT, null, 100, 359)));
        var result = useCase.saveDepositPolicy(user, clinic,
                new ManageDepositPolicyUseCase.DepositPolicyCommand(true, DepositMode.PERCENT, null, 1250, 1200));
        assertEquals(1250, result.percentBasisPoints());
        assertEquals(1200, result.qrTtlSeconds());
        assertEquals(1, audited.size());
    }
    @Test void checksPermissionBeforeReadingOrWriting() {
        allowed = false;
        assertThrows(com.jclinical.core.security.ClinicAccessDeniedException.class, () -> useCase.getDepositPolicy(user, clinic));
        assertTrue(stored.isEmpty());
    }
}
