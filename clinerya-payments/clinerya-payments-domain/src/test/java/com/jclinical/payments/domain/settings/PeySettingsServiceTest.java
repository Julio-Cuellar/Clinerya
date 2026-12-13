package com.jclinical.payments.domain.settings;

import com.jclinical.core.payments.CodiBankAccountsPort.BankAccount;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.payments.domain.account.DuplicatePeyApiKeyException;
import com.jclinical.payments.domain.secret.PeyApiKey;
import com.jclinical.payments.domain.settings.ManagePeySettingsUseCase.AccountSettings;
import com.jclinical.payments.domain.settings.ManagePeySettingsUseCase.Credentials;
import com.jclinical.payments.domain.settings.ManagePeySettingsUseCase.SecretKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.jclinical.payments.domain.settings.PeySettingsAuditPort.Action.*;
import static org.junit.jupiter.api.Assertions.*;

class PeySettingsServiceTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID CLINIC = UUID.randomUUID();
    private static final UUID BANK = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-14T12:00:00Z");
    private static final String KEY = "pey_test_settings_abcd";
    private static final String SECRET = "whsec_cGV5IHRlc3Qgc2VjcmV0";
    private static final String WEBHOOK = "a".repeat(43);
    private static final String ROTATED = "b".repeat(43);
    private static final String PATH = "/api/v1/public/payments/pey/webhook/";

    private final InMemoryPeySettings store = new InMemoryPeySettings();
    private final ArrayDeque<String> webhookKeys = new ArrayDeque<>(List.of(WEBHOOK, ROTATED, "c".repeat(43)));
    private final List<BankAccount> banks = List.of(new BankAccount(BANK, "Cuenta de prueba"));
    private final List<PeyApiKey> checked = new ArrayList<>();
    private PeyConnectionCheckPort.Status checkResult = PeyConnectionCheckPort.Status.OK;
    private boolean allowed = true;
    private final PeySettingsService settings = new PeySettingsService(store, store.accountPort, store,
            store, key -> {
                checked.add(key);
                return checkResult;
            }, (user, clinic) -> allowed && USER.equals(user),
            clinic -> CLINIC.equals(clinic) ? banks : List.of(),
            webhookKeys::remove, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void allOperationsRequireManagePermissionBeforeAccessingData() {
        allowed = false;
        List<Executable> operations = List.of(
                () -> settings.getSettings(USER, CLINIC),
                () -> settings.updateCredentials(USER, CLINIC, new Credentials(KEY, SECRET)),
                () -> settings.updateAccount(USER, CLINIC, new AccountSettings(null, BANK, true)),
                () -> settings.removeSecret(USER, CLINIC, SecretKind.API_KEY),
                () -> settings.rotateWebhookKey(USER, CLINIC),
                () -> settings.testConnection(USER, CLINIC),
                () -> settings.listBankAccounts(USER, CLINIC));
        operations.forEach(call -> assertThrows(ClinicAccessDeniedException.class, call));
        assertThrows(ClinicAccessDeniedException.class, () -> settings.getSettings(null, CLINIC));
        assertTrue(store.credentials.isEmpty());
        assertTrue(store.audit.isEmpty());
        assertTrue(checked.isEmpty());
        assertTrue(store.invalidations.isEmpty());
    }

    @Test
    void firstAccountSaveGeneratesPathAndRequiresEligibleAccount() {
        assertEquals(new PeySettingsView(false, null, false, null, null, null, false, false, null, null),
                settings.getSettings(USER, CLINIC));
        assertEquals(banks, settings.listBankAccounts(USER, CLINIC));
        assertThrows(IllegalArgumentException.class, () ->
                settings.updateAccount(USER, CLINIC, new AccountSettings(null, null, false)));
        assertThrows(IllegalArgumentException.class, () ->
                settings.updateAccount(USER, CLINIC, new AccountSettings(null, UUID.randomUUID(), false)));
        assertThrows(IllegalArgumentException.class, () ->
                settings.updateAccount(USER, CLINIC, new AccountSettings(" ref ", BANK, false)));
        assertThrows(IllegalArgumentException.class, () ->
                settings.updateAccount(USER, CLINIC, new AccountSettings(null, BANK, true)));
        assertTrue(store.credentials.isEmpty());

        PeySettingsView view = settings.updateAccount(USER, CLINIC, new AccountSettings(null, BANK, false));
        assertEquals(PATH + WEBHOOK, view.webhookPath());
        assertEquals(BANK, view.cashBankAccountId());
        assertFalse(view.canActivate());
        assertFalse(view.active());
    }

    @Test
    void credentialsAndAccountProduceHintAndAllowActivation() {
        PeySettingsView first = settings.updateCredentials(USER, CLINIC, new Credentials(KEY, SECRET));
        assertEquals(PATH + WEBHOOK, first.webhookPath());
        assertTrue(first.hasApiKey());
        assertTrue(first.hasWebhookSecret());
        assertEquals(PeyApiKey.of(KEY).hint(), first.apiKeyHint());
        assertFalse(first.canActivate());
        PeySettingsView active = settings.updateAccount(USER, CLINIC, new AccountSettings("account-1", BANK, true));
        assertTrue(active.active());
        assertTrue(active.canActivate());
        assertEquals("account-1", active.peyAccountRef());
        assertEquals(active, settings.getSettings(USER, CLINIC));
        assertEquals(List.of(CLINIC, CLINIC), store.invalidations);
        assertEquals(List.of(new InMemoryPeySettings.AuditEntry(CLINIC, USER, CREDENTIALS_UPDATED, NOW),
                new InMemoryPeySettings.AuditEntry(CLINIC, USER, ACCOUNT_UPDATED, NOW)), store.audit);
    }

    @Test
    void eachReplacementClearsOnlyItsVerificationAndOmittedValuesAreKept() {
        configure();
        settings.testConnection(USER, CLINIC);
        store.markWebhookVerified(CLINIC, NOW);
        PeySettingsView apiUpdated = settings.updateCredentials(USER, CLINIC, new Credentials("pey_test_replaced", null));
        assertNull(apiUpdated.connectionVerifiedAt());
        assertEquals(NOW, apiUpdated.webhookVerifiedAt());
        assertEquals(SECRET, store.findByClinic(CLINIC).orElseThrow().webhookSecret());

        settings.testConnection(USER, CLINIC);
        PeySettingsView secretUpdated = settings.updateCredentials(USER, CLINIC,
                new Credentials(null, "whsec_bmV3IHRlc3Qgc2VjcmV0"));
        assertEquals(NOW, secretUpdated.connectionVerifiedAt());
        assertNull(secretUpdated.webhookVerifiedAt());
        assertTrue(secretUpdated.active());
    }

    @Test
    void duplicateKeyFromAnotherClinicPreservesState() {
        configure();
        UUID other = UUID.randomUUID();
        assertThrows(DuplicatePeyApiKeyException.class,
                () -> settings.updateCredentials(USER, other, new Credentials(KEY, null)));
        assertTrue(store.findByClinic(other).isEmpty());
        assertEquals(2, store.audit.size());
        assertEquals(List.of(CLINIC, CLINIC), store.invalidations);
    }

    @ParameterizedTest
    @ValueSource(strings = {"whsec_", "whsec_***", "cGV5IHRlc3Qgc2VjcmV0", ""})
    void invalidWebhookSecretHasAStableMessage(String value) {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () ->
                settings.updateCredentials(USER, CLINIC, new Credentials(KEY, value)));
        assertEquals("El secreto del webhook no es válido: debe ser el valor whsec_… que muestra Pey",
                error.getMessage());
        assertTrue(store.credentials.isEmpty());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"pey_test_ invalid", " pey_test_invalid", "pey_test_\u00a0invalid", "pey_test_\u0000invalid"})
    void rejectsMissingOrMalformedApiKey(String key) {
        assertThrows(IllegalArgumentException.class,
                () -> settings.updateCredentials(USER, CLINIC, new Credentials(key, null)));
        assertThrows(IllegalArgumentException.class,
                () -> settings.updateCredentials(USER, CLINIC, new Credentials("a".repeat(513), null)));
        assertTrue(store.credentials.isEmpty());
    }

    @Test
    void apiKeyRemovalDisablesAccountAndClearsConnectionVerification() {
        configure();
        settings.testConnection(USER, CLINIC);
        store.markWebhookVerified(CLINIC, NOW);
        int previousInvalidations = store.invalidations.size();
        PeySettingsView removed = settings.removeSecret(USER, CLINIC, SecretKind.API_KEY);
        assertFalse(removed.active());
        assertFalse(removed.canActivate());
        assertFalse(removed.hasApiKey());
        assertNull(removed.apiKeyHint());
        assertNull(removed.connectionVerifiedAt());
        assertEquals(NOW, removed.webhookVerifiedAt());
        assertTrue(removed.hasWebhookSecret());
        assertFalse(store.accounts.get(CLINIC).active());
        assertEquals(List.of(CLINIC), store.invalidations.subList(previousInvalidations, store.invalidations.size()));
        assertEquals(SECRET_REMOVED_API_KEY, store.audit.getLast().action());
    }

    @Test
    void webhookSecretRemovalClearsItsVerificationAndRequiresSecretToActivateAgain() {
        configure();
        store.markWebhookVerified(CLINIC, NOW);
        PeySettingsView removed = settings.removeSecret(USER, CLINIC, SecretKind.WEBHOOK_SECRET);
        assertFalse(removed.hasWebhookSecret());
        assertFalse(removed.canActivate());
        // Sin secreto no se pueden autenticar los webhooks: seguir emitiendo QR dejaria pagos sin confirmar.
        assertFalse(removed.active());
        assertFalse(store.accounts.get(CLINIC).active());
        assertNull(removed.webhookVerifiedAt());
        assertTrue(removed.hasApiKey());
        assertThrows(IllegalArgumentException.class,
                () -> settings.updateAccount(USER, CLINIC, new AccountSettings(null, BANK, true)));
        assertEquals(List.of(CLINIC, CLINIC, CLINIC), store.invalidations);
        assertEquals(SECRET_REMOVED_WEBHOOK_SECRET, store.audit.getLast().action());
    }

    @Test
    void rotatingWebhookKeyReplacesLookupAndPreservesSecrets() {
        configure();
        store.markWebhookVerified(CLINIC, NOW);
        assertEquals(PATH + ROTATED, settings.rotateWebhookKey(USER, CLINIC).webhookPath());
        assertTrue(store.findByWebhookKey(WEBHOOK).isEmpty());
        assertEquals(CLINIC, store.findByWebhookKey(ROTATED).orElseThrow().clinicId());
        assertEquals(SECRET, store.findByWebhookKey(ROTATED).orElseThrow().webhookSecret());
        assertNull(settings.getSettings(USER, CLINIC).webhookVerifiedAt());
        assertEquals(List.of(CLINIC, CLINIC, CLINIC), store.invalidations);
        assertEquals(WEBHOOK_KEY_ROTATED, store.audit.getLast().action());
    }

    @Test
    void emptyRemovalDoesNotCreateSettingsAndExplicitRotationCanCreateThem() {
        assertNull(settings.removeSecret(USER, CLINIC, SecretKind.API_KEY).webhookPath());
        assertEquals(PATH + WEBHOOK, settings.rotateWebhookKey(USER, CLINIC).webhookPath());
    }

    @Test
    void testsOnlyConfiguredKeysAndRecordsSuccessfulVerification() {
        assertEquals(ConnectionTestResult.Status.NOT_CONFIGURED, settings.testConnection(USER, CLINIC).status());
        assertTrue(checked.isEmpty());
        assertTrue(store.credentials.isEmpty());
        assertEquals(CONNECTION_TESTED, store.audit.getLast().action());
        assertTrue(store.invalidations.isEmpty());

        settings.updateCredentials(USER, CLINIC, new Credentials(KEY, null));
        for (PeyConnectionCheckPort.Status failure :
                List.of(PeyConnectionCheckPort.Status.INVALID_KEY, PeyConnectionCheckPort.Status.UNREACHABLE)) {
            checkResult = failure;
            assertEquals(failure.name(), settings.testConnection(USER, CLINIC).status().name());
            assertNull(settings.getSettings(USER, CLINIC).connectionVerifiedAt());
        }
        assertEquals(List.of(CLINIC), store.invalidations);

        checkResult = PeyConnectionCheckPort.Status.OK;
        assertEquals(ConnectionTestResult.Status.OK, settings.testConnection(USER, CLINIC).status());
        assertEquals(List.of(PeyApiKey.of(KEY), PeyApiKey.of(KEY), PeyApiKey.of(KEY)), checked);
        assertEquals(NOW, settings.getSettings(USER, CLINIC).connectionVerifiedAt());
        assertEquals(CONNECTION_TESTED, store.audit.getLast().action());
        assertEquals(List.of(CLINIC, CLINIC), store.invalidations);
    }

    private void configure() {
        settings.updateCredentials(USER, CLINIC, new Credentials(KEY, SECRET));
        settings.updateAccount(USER, CLINIC, new AccountSettings(null, BANK, true));
    }
}
