package com.jclinical.payments.domain.policy;

import com.jclinical.payments.domain.account.ClinicPeyAccount;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.account.PeyAccountNotConfiguredException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DepositPolicyServiceTest {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID OTHER_CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000002");
    private static final UUID BANK = UUID.fromString("a0000000-0000-0000-0000-000000000001");
    private static final Duration TTL = Duration.ofMinutes(30);
    /** Límite CoDi de prueba: 50 000,00 MXN. */
    private static final long MAX_CHARGE = 5_000_000L;
    private static final Duration MAX_TTL = Duration.ofHours(1);

    private final Map<UUID, DepositPolicy> policies = new HashMap<>();
    private final Map<UUID, ClinicPeyAccount> accounts = new HashMap<>();
    private DepositPolicyService service;

    @BeforeEach
    void setUp() {
        DepositPolicyPort policyPort = new DepositPolicyPort() {
            @Override
            public Optional<DepositPolicy> findByClinic(UUID clinicId) {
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
        service = new DepositPolicyService(policyPort, accountPort, new DepositLimits(MAX_CHARGE, MAX_TTL));
        accounts.put(CLINIC, new ClinicPeyAccount(CLINIC, "acct_1", BANK, null, true));
    }

    // ---- política fija ----

    @Test
    void aFixedPolicyQuotesItsAmountInCentsAndTheClinicQrTtl() {
        policies.put(CLINIC, DepositPolicy.fixed(CLINIC, true, 15_000L, TTL));

        DepositQuote quote = service.quoteDeposit(CLINIC, 80_000L);

        assertEquals(DepositQuote.Decision.REQUIRED, quote.decision());
        assertEquals(15_000L, quote.amountCents());
        assertEquals(TTL, quote.qrTtl());
    }

    @Test
    void aFixedDepositNeverExceedsTheServiceTotal() {
        policies.put(CLINIC, DepositPolicy.fixed(CLINIC, true, 15_000L, TTL));

        DepositQuote quote = service.quoteDeposit(CLINIC, 9_990L);

        assertEquals(DepositQuote.Decision.REQUIRED, quote.decision());
        assertEquals(9_990L, quote.amountCents());
    }

    @Test
    void aFixedPolicyOfOneCentIsQuotedAsOneCent() {
        policies.put(CLINIC, DepositPolicy.fixed(CLINIC, true, 1L, TTL));

        assertEquals(1L, service.quoteDeposit(CLINIC, 80_000L).amountCents());
    }

    // ---- política porcentual y redondeo ----

    @ParameterizedTest(name = "{0} centavos al {1} bp => {2} centavos")
    @CsvSource({
            "10000, 2500, 2500",    // 25 % exacto
            "10001, 1500, 1500",    // 1500,15 -> 1500 (baja)
            "1005, 1500, 151",      // 150,75 -> 151 (sube)
            "1003, 1500, 150",      // 150,45 -> 150
            "3, 5000, 2",           // 1,5 -> 2 (mitad hacia arriba)
            "1, 5000, 1",           // 0,5 -> 1
            "999999, 10000, 999999",// 100 % = total
            "1, 10000, 1",
            "123456, 3333, 41148"   // 41147,8848 -> 41148
    })
    void percentIsRoundedHalfUpToTheCent(long total, int basisPoints, long expected) {
        policies.put(CLINIC, DepositPolicy.percent(CLINIC, true, basisPoints, TTL));

        assertEquals(expected, service.quoteDeposit(CLINIC, total).amountCents());
    }

    @Test
    void percentOfAHalfCentBelowStaysDown() {
        policies.put(CLINIC, DepositPolicy.percent(CLINIC, true, 4_999, TTL));

        // 3 * 0,4999 = 1,4997 -> 1
        assertEquals(1L, service.quoteDeposit(CLINIC, 3L).amountCents());
    }

    @Test
    void aPercentThatRoundsToZeroMeansNoDeposit() {
        policies.put(CLINIC, DepositPolicy.percent(CLINIC, true, 4_999, TTL));

        // 1 * 0,4999 = 0,4999 -> 0
        DepositQuote quote = service.quoteDeposit(CLINIC, 1L);

        assertEquals(DepositQuote.Decision.NOT_REQUIRED, quote.decision());
        assertEquals(0L, quote.amountCents());
    }

    @Test
    void aFreeServiceHasNoDepositEvenWithAnEnabledPolicy() {
        policies.put(CLINIC, DepositPolicy.fixed(CLINIC, true, 15_000L, TTL));
        policies.put(OTHER_CLINIC, DepositPolicy.percent(OTHER_CLINIC, true, 2_500, TTL));

        assertEquals(DepositQuote.Decision.NOT_REQUIRED, service.quoteDeposit(CLINIC, 0L).decision());
        assertEquals(DepositQuote.Decision.NOT_REQUIRED, service.quoteDeposit(OTHER_CLINIC, 0L).decision());
    }

    @Test
    void aNegativeTotalIsRejected() {
        policies.put(CLINIC, DepositPolicy.fixed(CLINIC, true, 15_000L, TTL));

        assertThrows(IllegalArgumentException.class, () -> service.quoteDeposit(CLINIC, -1L));
    }

    @Test
    void aTotalThatWouldOverflowThePercentCalculationIsRejected() {
        policies.put(CLINIC, DepositPolicy.percent(CLINIC, true, 2_500, TTL));

        assertThrows(IllegalArgumentException.class, () -> service.quoteDeposit(CLINIC, Long.MAX_VALUE));
    }

    // ---- sin anticipo ----

    @Test
    void aDisabledPolicyMeansNoDepositAndDoesNotNeedAnAccount() {
        policies.put(OTHER_CLINIC, DepositPolicy.fixed(OTHER_CLINIC, false, 15_000L, TTL));

        DepositQuote quote = service.quoteDeposit(OTHER_CLINIC, 80_000L);

        assertEquals(DepositQuote.Decision.NOT_REQUIRED, quote.decision());
        assertEquals(0L, quote.amountCents());
    }

    @Test
    void aClinicWithoutAPolicyHasNoDeposit() {
        assertEquals(DepositQuote.Decision.NOT_REQUIRED, service.quoteDeposit(CLINIC, 80_000L).decision());
    }

    // ---- cuenta ----

    @Test
    void anEnabledPolicyWithoutAPeyAccountFailsClosed() {
        policies.put(OTHER_CLINIC, DepositPolicy.fixed(OTHER_CLINIC, true, 15_000L, TTL));

        PeyAccountNotConfiguredException error = assertThrows(PeyAccountNotConfiguredException.class,
                () -> service.quoteDeposit(OTHER_CLINIC, 80_000L));
        assertEquals(OTHER_CLINIC, error.clinicId());
    }

    @Test
    void anInactiveAccountIsTreatedAsNotConfigured() {
        policies.put(CLINIC, DepositPolicy.fixed(CLINIC, true, 15_000L, TTL));
        accounts.put(CLINIC, new ClinicPeyAccount(CLINIC, "acct_1", BANK, null, false));

        assertThrows(PeyAccountNotConfiguredException.class, () -> service.quoteDeposit(CLINIC, 80_000L));
    }

    @Test
    void theAccountOfAnotherClinicIsNeverUsed() {
        policies.put(OTHER_CLINIC, DepositPolicy.fixed(OTHER_CLINIC, true, 15_000L, TTL));
        // CLINIC sí tiene cuenta; OTHER_CLINIC no.
        assertThrows(PeyAccountNotConfiguredException.class, () -> service.quoteDeposit(OTHER_CLINIC, 80_000L));
    }

    // ---- límite CoDi ----

    @Test
    void anAmountEqualToTheCodiLimitIsAllowed() {
        policies.put(CLINIC, DepositPolicy.fixed(CLINIC, true, MAX_CHARGE, TTL));

        DepositQuote quote = service.quoteDeposit(CLINIC, MAX_CHARGE * 2);

        assertEquals(DepositQuote.Decision.REQUIRED, quote.decision());
        assertEquals(MAX_CHARGE, quote.amountCents());
    }

    @Test
    void anAmountOverTheCodiLimitIsReportedNotIssued() {
        policies.put(CLINIC, DepositPolicy.fixed(CLINIC, true, MAX_CHARGE + 1, TTL));

        DepositQuote quote = service.quoteDeposit(CLINIC, MAX_CHARGE * 2);

        assertEquals(DepositQuote.Decision.EXCEEDS_CODI_LIMIT, quote.decision());
        assertEquals(MAX_CHARGE + 1, quote.amountCents());
        assertTrue(quote.amountCents() > MAX_CHARGE);
    }

    @Test
    void aPercentOverTheLimitIsAlsoReported() {
        policies.put(CLINIC, DepositPolicy.percent(CLINIC, true, 10_000, TTL));

        assertEquals(DepositQuote.Decision.EXCEEDS_CODI_LIMIT, service.quoteDeposit(CLINIC, MAX_CHARGE + 1).decision());
    }

    // ---- qr_ttl ----

    @Test
    void aQrTtlEqualToPeyMaximumIsAllowed() {
        policies.put(CLINIC, DepositPolicy.fixed(CLINIC, true, 15_000L, MAX_TTL));

        assertEquals(MAX_TTL, service.quoteDeposit(CLINIC, 80_000L).qrTtl());
    }

    @Test
    void aStoredQrTtlAboveTheCurrentPeyMaximumFailsClosedWhenQuoting() {
        policies.put(CLINIC, DepositPolicy.fixed(CLINIC, true, 15_000L, MAX_TTL.plusSeconds(1)));

        QrTtlOutOfRangeException error = assertThrows(QrTtlOutOfRangeException.class,
                () -> service.quoteDeposit(CLINIC, 80_000L));
        assertEquals(MAX_TTL.plusSeconds(1), error.requested());
        assertEquals(MAX_TTL, error.max());
    }

    @Test
    void configuringAPolicyWithQrTtlAbovePeyMaximumIsRejectedAndNotSaved() {
        DepositPolicy tooLong = DepositPolicy.fixed(CLINIC, true, 15_000L, MAX_TTL.plusSeconds(1));

        assertThrows(QrTtlOutOfRangeException.class, () -> service.configure(tooLong));
        assertTrue(policies.isEmpty());
    }

    @Test
    void configuringAValidPolicySavesIt() {
        DepositPolicy valid = DepositPolicy.fixed(CLINIC, true, 15_000L, MAX_TTL);

        service.configure(valid);

        assertSame(valid, policies.get(CLINIC));
    }

    @Test
    void theQrTtlMustAlsoBeConsistentEvenWhenThePolicyIsDisabled() {
        DepositPolicy tooLong = DepositPolicy.fixed(CLINIC, false, 15_000L, MAX_TTL.plusSeconds(1));

        assertThrows(QrTtlOutOfRangeException.class, () -> service.configure(tooLong));
    }

    @Test
    void constructorRequiresItsCollaborators() {
        DepositLimits limits = new DepositLimits(MAX_CHARGE, MAX_TTL);
        assertThrows(NullPointerException.class, () -> new DepositPolicyService(null, new NoAccounts(), limits));
        assertThrows(NullPointerException.class, () -> new DepositPolicyService(new NoPolicies(), null, limits));
        assertThrows(NullPointerException.class, () -> new DepositPolicyService(new NoPolicies(), new NoAccounts(), null));
    }

    @Test
    void quotingRequiresAClinic() {
        assertThrows(NullPointerException.class, () -> service.quoteDeposit(null, 100L));
    }

    private static final class NoPolicies implements DepositPolicyPort {
        @Override
        public Optional<DepositPolicy> findByClinic(UUID clinicId) {
            return Optional.empty();
        }

        @Override
        public void save(DepositPolicy policy) {
        }
    }

    private static final class NoAccounts implements ClinicPeyAccountPort {
        @Override
        public Optional<ClinicPeyAccount> findByClinic(UUID clinicId) {
            return Optional.empty();
        }

        @Override
        public void save(ClinicPeyAccount account) {
        }
    }
}
