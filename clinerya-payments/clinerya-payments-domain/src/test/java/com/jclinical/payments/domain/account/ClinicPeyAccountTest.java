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
        ClinicPeyAccount account = new ClinicPeyAccount(CLINIC, "acct_123", BANK, "vault:pey/clinic-1", true);

        assertEquals(CLINIC, account.clinicId());
        assertEquals("acct_123", account.peyAccountRef());
        assertEquals(BANK, account.cashBankAccountId());
        assertEquals("vault:pey/clinic-1", account.apiKeyRef());
        assertTrue(account.active());
    }

    @Test
    void theApiKeyReferenceIsOptionalButNeverBlank() {
        assertEquals(null, new ClinicPeyAccount(CLINIC, "acct_123", BANK, null, true).apiKeyRef());
        assertThrows(IllegalArgumentException.class, () -> new ClinicPeyAccount(CLINIC, "acct_123", BANK, "  ", true));
    }

    @Test
    void requiredFieldsAreValidated() {
        assertThrows(NullPointerException.class, () -> new ClinicPeyAccount(null, "acct", BANK, null, true));
        assertThrows(NullPointerException.class, () -> new ClinicPeyAccount(CLINIC, null, BANK, null, true));
        assertThrows(NullPointerException.class, () -> new ClinicPeyAccount(CLINIC, "acct", null, null, true));
        assertThrows(IllegalArgumentException.class, () -> new ClinicPeyAccount(CLINIC, " ", BANK, null, true));
        assertThrows(IllegalArgumentException.class,
                () -> new ClinicPeyAccount(CLINIC, "x".repeat(101), BANK, null, true));
        assertThrows(IllegalArgumentException.class,
                () -> new ClinicPeyAccount(CLINIC, "acct", BANK, "k".repeat(201), true));
    }

    @Test
    void anInactiveAccountIsRepresentable() {
        assertFalse(new ClinicPeyAccount(CLINIC, "acct_123", BANK, null, false).active());
    }

    @Test
    void thePeyAccountReferenceIsTrimmedOfSurroundingSpacesByRejectingThem() {
        assertThrows(IllegalArgumentException.class, () -> new ClinicPeyAccount(CLINIC, " acct", BANK, null, true));
    }
}
