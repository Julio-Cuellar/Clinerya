package com.jclinical.core.payments;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DepositQuoteResultTest {

    @Test
    void aRequiredQuoteCarriesAPositiveAmountInCents() {
        DepositQuoteResult result = DepositQuoteResult.required(15_000L);

        assertEquals(DepositQuoteResult.Outcome.REQUIRED, result.outcome());
        assertEquals(15_000L, result.amountCents());
        assertTrue(result.requiresDeposit());
        assertFalse(result.needsReview());
    }

    @Test
    void notRequiredHasNoAmount() {
        DepositQuoteResult result = DepositQuoteResult.notRequired();

        assertEquals(0L, result.amountCents());
        assertFalse(result.requiresDeposit());
        assertFalse(result.needsReview());
    }

    @Test
    void theUnavailableOutcomesNeverExposeAnAmountAndNeedReview() {
        for (DepositQuoteResult result : new DepositQuoteResult[]{
                DepositQuoteResult.exceedsLimit(), DepositQuoteResult.notConfigured()}) {
            assertEquals(0L, result.amountCents());
            assertFalse(result.requiresDeposit());
            assertTrue(result.needsReview());
        }
    }

    @Test
    void anInconsistentCombinationIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> DepositQuoteResult.required(0L));
        assertThrows(IllegalArgumentException.class, () -> DepositQuoteResult.required(-1L));
        assertThrows(IllegalArgumentException.class,
                () -> new DepositQuoteResult(DepositQuoteResult.Outcome.NOT_REQUIRED, 100L));
        assertThrows(IllegalArgumentException.class,
                () -> new DepositQuoteResult(DepositQuoteResult.Outcome.EXCEEDS_LIMIT, 100L));
        assertThrows(NullPointerException.class, () -> new DepositQuoteResult(null, 0L));
    }
}
