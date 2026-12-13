package com.jclinical.payments.domain.account;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClinicPeyAccountTest {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID BANK = UUID.fromString("a0000000-0000-0000-0000-000000000001");

    @Test
    void anAccountKeepsItsFieldsAndTheCashBankAccountForAccounting() {
        ClinicPeyAccount account = new ClinicPeyAccount(CLINIC, "acct_123", BANK, true);

        assertEquals(CLINIC, account.clinicId());
        assertEquals("acct_123", account.peyAccountRef());
        assertEquals(BANK, account.cashBankAccountId());
        assertTrue(account.active());
    }

    @Test
    void thePeyAccountReferenceIsOptionalBecauseThePeyApiKeyHasADefaultCodiAccount() {
        assertEquals(null, new ClinicPeyAccount(CLINIC, null, BANK, true).peyAccountRef());
    }

    @Test
    void requiredFieldsAreValidated() {
        assertThrows(NullPointerException.class, () -> new ClinicPeyAccount(null, "acct", BANK, true));
        assertThrows(NullPointerException.class, () -> new ClinicPeyAccount(CLINIC, "acct", null, true));
        assertThrows(IllegalArgumentException.class, () -> new ClinicPeyAccount(CLINIC, " ", BANK, true));
        assertThrows(IllegalArgumentException.class,
                () -> new ClinicPeyAccount(CLINIC, "x".repeat(101), BANK, true));
    }

    @Test
    void anInactiveAccountIsRepresentable() {
        assertFalse(new ClinicPeyAccount(CLINIC, "acct_123", BANK, false).active());
    }

    @Test
    void thePeyAccountReferenceIsTrimmedOfSurroundingSpacesByRejectingThem() {
        assertThrows(IllegalArgumentException.class, () -> new ClinicPeyAccount(CLINIC, " acct", BANK, true));
    }
}
