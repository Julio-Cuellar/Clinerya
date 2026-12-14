package com.jclinical.payments.domain.policy;

import com.jclinical.core.payments.DepositQuotePort;
import com.jclinical.core.payments.DepositQuoteResult;
import com.jclinical.payments.domain.account.ClinicPeyAccount;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** A3: el contrato público de core se alimenta solo de {@code quoteDeposit}; nunca inventa un monto. */
class ClinicDepositQuoteTest {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID BANK = UUID.fromString("a0000000-0000-0000-0000-000000000001");
    private static final Duration TTL = Duration.ofMinutes(30);

    private final Map<UUID, DepositPolicy> policies = new HashMap<>();
    private final Map<UUID, ClinicPeyAccount> accounts = new HashMap<>();
    private DepositQuotePort quotes;
    private boolean failReading;

    @BeforeEach
    void setUp() {
        DepositPolicyPort policyPort = new DepositPolicyPort() {
            @Override
            public Optional<DepositPolicy> findByClinic(UUID clinicId) {
                if (failReading) {
                    throw new IllegalStateException("base de datos caida");
                }
                return Optional.ofNullable(policies.get(clinicId));
            }

            @Override
            public void save(DepositPolicy policy) {
                policies.put(policy.clinicId(), policy);
            }
        };
        ClinicPeyAccountPort accountPort = new ClinicPeyAccountPort() {
            @Override
            public Optional<ClinicPeyAccount> findByClinic(UUID clinicId) {
                return Optional.ofNullable(accounts.get(clinicId));
            }

            @Override
            public void save(ClinicPeyAccount account) {
                accounts.put(account.clinicId(), account);
            }
        };
        quotes = new ClinicDepositQuote(new DepositPolicyService(policyPort, accountPort,
                new DepositLimits(5_000_000L, Duration.ofHours(1))));
        accounts.put(CLINIC, new ClinicPeyAccount(CLINIC, "acct_1", BANK, null, true));
    }

    @Test
    void aClinicWithoutPolicyDoesNotRequireADeposit() {
        assertEquals(DepositQuoteResult.notRequired(), quotes.quote(CLINIC, 80_000L));
    }

    @Test
    void aFixedPolicyReturnsTheAmountComputedByThePolicyInCents() {
        policies.put(CLINIC, DepositPolicy.fixed(CLINIC, true, 15_000L, TTL));

        assertEquals(DepositQuoteResult.required(15_000L), quotes.quote(CLINIC, 80_000L));
    }

    @Test
    void aPercentPolicyRoundsHalfUpToTheCent() {
        policies.put(CLINIC, DepositPolicy.percent(CLINIC, true, 3_333, TTL));

        // 100 centavos * 33.33 % = 33.33 -> 33
        assertEquals(DepositQuoteResult.required(33L), quotes.quote(CLINIC, 100L));
    }

    @Test
    void anAmountOverTheCodiLimitIsNotAnAmountItIsAReviewNotice() {
        policies.put(CLINIC, DepositPolicy.fixed(CLINIC, true, 6_000_000L, TTL));

        DepositQuoteResult result = quotes.quote(CLINIC, 9_000_000L);

        assertEquals(DepositQuoteResult.exceedsLimit(), result);
        assertEquals(0L, result.amountCents());
    }

    @Test
    void anActivePolicyWithoutAnActivePeyAccountIsNotConfigured() {
        policies.put(CLINIC, DepositPolicy.fixed(CLINIC, true, 15_000L, TTL));
        accounts.put(CLINIC, new ClinicPeyAccount(CLINIC, "acct_1", BANK, null, false));

        assertEquals(DepositQuoteResult.notConfigured(), quotes.quote(CLINIC, 80_000L));
    }

    @Test
    void aStoredQrTtlAbovePeysMaximumIsAConfigurationProblemNotACharge() {
        policies.put(CLINIC, DepositPolicy.fixed(CLINIC, true, 15_000L, Duration.ofHours(2)));

        assertEquals(DepositQuoteResult.notConfigured(), quotes.quote(CLINIC, 80_000L));
    }

    @Test
    void anUnexpectedFailureIsNotSwallowedSoNothingIsBookedForFreeByMistake() {
        failReading = true;

        assertThrows(IllegalStateException.class, () -> quotes.quote(CLINIC, 80_000L));
    }

    @Test
    void aNegativeTotalIsRejectedBySourceOfTruth() {
        assertThrows(IllegalArgumentException.class, () -> quotes.quote(CLINIC, -1L));
    }
}
