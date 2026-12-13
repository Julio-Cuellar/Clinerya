package com.jclinical.payments.domain.settings;

import com.jclinical.core.payments.CodiBankAccountsPort.BankAccount;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.payments.domain.account.ClinicPeyAccount;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import com.jclinical.payments.domain.account.PeyCredentials;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.secret.PeyApiKey;
import com.jclinical.payments.domain.settings.PeySettingsAuditPort.Action;
import com.jclinical.payments.domain.webhook.StandardWebhookSignature;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** Administra la configuración de Pey por clínica. Las escrituras se ejecutan en una transacción del adaptador. */
public class PeySettingsService implements ManagePeySettingsUseCase {

    private static final String WEBHOOK_PATH_PREFIX = "/api/v1/public/payments/pey/webhook/";
    private static final Pattern API_KEY_FORMAT = Pattern.compile("[^\\s\\p{Cc}]{1,512}", Pattern.UNICODE_CHARACTER_CLASS);
    private static final long WEBHOOK_TOLERANCE_SECONDS = 300;
    private static final String INVALID_WEBHOOK_SECRET =
            "El secreto del webhook no es válido: debe ser el valor whsec_… que muestra Pey";

    private final ClinicPeyCredentialsPort credentials;
    private final ClinicPeyAccountPort accounts;
    private final PeyClientProvider clients;
    private final PeySettingsAuditPort audit;
    private final PeyConnectionCheckPort connection;
    private final PeySettingsPermissionPort permissions;
    private final ClinicBankAccountsPort bankAccounts;
    private final Supplier<String> webhookKeys;
    private final Clock clock;

    /** Recibe los puertos de configuración, la fuente de claves de URL y el reloj para auditoría y verificación UTC. */
    public PeySettingsService(ClinicPeyCredentialsPort credentials, ClinicPeyAccountPort accounts,
                              PeyClientProvider clients, PeySettingsAuditPort audit, PeyConnectionCheckPort connection,
                              PeySettingsPermissionPort permissions, ClinicBankAccountsPort bankAccounts,
                              Supplier<String> webhookKeys, Clock clock) {
        this.credentials = credentials;
        this.accounts = accounts;
        this.clients = clients;
        this.audit = audit;
        this.connection = connection;
        this.permissions = permissions;
        this.bankAccounts = bankAccounts;
        this.webhookKeys = webhookKeys;
        this.clock = clock;
    }

    @Override
    public PeySettingsView getSettings(UUID actingUserId, UUID clinicId) {
        requireManage(actingUserId, clinicId);
        return view(currentCredentials(clinicId), currentAccount(clinicId));
    }

    @Override
    public PeySettingsView updateCredentials(UUID actingUserId, UUID clinicId, Credentials input) {
        requireManage(actingUserId, clinicId);
        if (input.apiKey() == null && input.webhookSecret() == null) {
            throw new IllegalArgumentException("Ingresa la API key o el secreto del webhook de Pey.");
        }

        PeyApiKey providedKey = input.apiKey() == null ? null : validateApiKey(input.apiKey());
        String providedSecret = input.webhookSecret() == null ? null : validateWebhookSecret(input.webhookSecret());
        PeyCredentials previous = currentCredentials(clinicId);
        if (previous == null) {
            previous = PeyCredentials.empty(clinicId, webhookKeys.get());
        }
        PeyApiKey apiKey = providedKey == null ? previous.apiKey() : providedKey;
        String webhookSecret = providedSecret == null ? previous.webhookSecret() : providedSecret;
        PeyCredentials updated = new PeyCredentials(clinicId, apiKey, webhookSecret, previous.webhookKey(),
                Objects.equals(previous.apiKey(), apiKey) ? previous.connectionVerifiedAt() : null,
                Objects.equals(previous.webhookSecret(), webhookSecret) ? previous.webhookVerifiedAt() : null);

        credentials.save(updated, actingUserId);
        changed(clinicId, actingUserId, Action.CREDENTIALS_UPDATED);
        return view(updated, currentAccount(clinicId));
    }

    @Override
    public PeySettingsView updateAccount(UUID actingUserId, UUID clinicId, AccountSettings input) {
        requireManage(actingUserId, clinicId);
        UUID bankId = input.cashBankAccountId();
        if (bankId == null) {
            throw new IllegalArgumentException("Selecciona la cuenta bancaria para recibir abonos CoDi.");
        }
        if (bankAccounts.listEligible(clinicId).stream().noneMatch(bank -> bankId.equals(bank.id()))) {
            throw new IllegalArgumentException("Selecciona una cuenta bancaria elegible de esta clínica.");
        }

        ClinicPeyAccount updated = new ClinicPeyAccount(clinicId, input.peyAccountRef(), bankId, input.active());
        PeyCredentials existing = currentCredentials(clinicId);
        if (updated.active() && !canActivate(existing, updated)) {
            throw new IllegalArgumentException("Para activar Pey, configura la API key, el secreto del webhook y la cuenta bancaria CoDi.");
        }
        if (existing == null) {
            existing = PeyCredentials.empty(clinicId, webhookKeys.get());
            credentials.save(existing, actingUserId);
        }
        accounts.save(updated);
        changed(clinicId, actingUserId, Action.ACCOUNT_UPDATED);
        return view(existing, updated);
    }

    @Override
    public PeySettingsView removeSecret(UUID actingUserId, UUID clinicId, SecretKind kind) {
        requireManage(actingUserId, clinicId);
        PeyCredentials existing = currentCredentials(clinicId);
        ClinicPeyAccount account = currentAccount(clinicId);
        boolean removingApiKey = kind == SecretKind.API_KEY;

        if (existing != null) {
            existing = removingApiKey
                    ? new PeyCredentials(clinicId, null, existing.webhookSecret(), existing.webhookKey(),
                            null, existing.webhookVerifiedAt())
                    : new PeyCredentials(clinicId, existing.apiKey(), null, existing.webhookKey(),
                            existing.connectionVerifiedAt(), null);
            credentials.save(existing, actingUserId);
        }
        // Sin API key no se emite; sin secreto no se pueden autenticar los webhooks y los pagos quedarian sin confirmar.
        if (account != null && account.active()) {
            account = new ClinicPeyAccount(clinicId, account.peyAccountRef(), account.cashBankAccountId(), false);
            accounts.save(account);
        }
        changed(clinicId, actingUserId, removingApiKey ? Action.SECRET_REMOVED_API_KEY : Action.SECRET_REMOVED_WEBHOOK_SECRET);
        return view(existing, account);
    }

    @Override
    public PeySettingsView rotateWebhookKey(UUID actingUserId, UUID clinicId) {
        requireManage(actingUserId, clinicId);
        PeyCredentials existing = currentCredentials(clinicId);
        String newKey = webhookKeys.get();
        PeyCredentials updated = existing == null
                ? PeyCredentials.empty(clinicId, newKey)
                : new PeyCredentials(clinicId, existing.apiKey(), existing.webhookSecret(), newKey,
                        existing.connectionVerifiedAt(), null);
        credentials.save(updated, actingUserId);
        changed(clinicId, actingUserId, Action.WEBHOOK_KEY_ROTATED);
        return view(updated, currentAccount(clinicId));
    }

    @Override
    public ConnectionTestResult testConnection(UUID actingUserId, UUID clinicId) {
        requireManage(actingUserId, clinicId);
        PeyCredentials existing = currentCredentials(clinicId);
        ConnectionTestResult result;
        if (existing == null || !existing.hasApiKey()) {
            result = new ConnectionTestResult(ConnectionTestResult.Status.NOT_CONFIGURED, "Guarda la API key de Pey primero.");
        } else {
            result = switch (connection.check(existing.apiKey())) {
                case OK -> new ConnectionTestResult(ConnectionTestResult.Status.OK, "Conexión con Pey verificada.");
                case INVALID_KEY -> new ConnectionTestResult(ConnectionTestResult.Status.INVALID_KEY,
                        "Pey rechazó la API key. Revisa el valor en el portal de Pey.");
                case UNREACHABLE -> new ConnectionTestResult(ConnectionTestResult.Status.UNREACHABLE,
                        "No se pudo verificar la conexión con Pey. Intenta de nuevo en unos minutos.");
            };
        }
        Instant at = clock.instant();
        audit.record(clinicId, actingUserId, Action.CONNECTION_TESTED, at);
        if (result.status() == ConnectionTestResult.Status.OK) {
            credentials.markConnectionVerified(clinicId, at);
            clients.invalidate(clinicId);
        }
        return result;
    }

    @Override
    public List<BankAccount> listBankAccounts(UUID actingUserId, UUID clinicId) {
        requireManage(actingUserId, clinicId);
        return bankAccounts.listEligible(clinicId);
    }

    private void requireManage(UUID userId, UUID clinicId) {
        if (userId == null || !permissions.canManageIntegrations(userId, clinicId)) {
            throw new ClinicAccessDeniedException("Solo quien administra las integraciones puede configurar Pey.");
        }
    }

    private void changed(UUID clinicId, UUID actingUserId, Action action) {
        audit.record(clinicId, actingUserId, action, clock.instant());
        clients.invalidate(clinicId);
    }

    private PeyCredentials currentCredentials(UUID clinicId) {
        return credentials.findByClinic(clinicId).orElse(null);
    }

    private ClinicPeyAccount currentAccount(UUID clinicId) {
        return accounts.findByClinic(clinicId).orElse(null);
    }

    private static PeyApiKey validateApiKey(String input) {
        if (!API_KEY_FORMAT.matcher(input).matches()) {
            throw new IllegalArgumentException("La API key de Pey debe tener entre 1 y 512 caracteres, sin espacios.");
        }
        return PeyApiKey.of(input);
    }

    private static String validateWebhookSecret(String input) {
        try {
            String secret = input.strip();
            if (!secret.startsWith("whsec_")) {
                throw new IllegalArgumentException();
            }
            new StandardWebhookSignature(secret, WEBHOOK_TOLERANCE_SECONDS);
            return secret;
        } catch (IllegalArgumentException invalidSecret) {
            throw new IllegalArgumentException(INVALID_WEBHOOK_SECRET);
        }
    }

    private static boolean canActivate(PeyCredentials credentials, ClinicPeyAccount account) {
        return credentials != null && credentials.hasApiKey() && credentials.hasWebhookSecret() && account != null;
    }

    private static PeySettingsView view(PeyCredentials credentials, ClinicPeyAccount account) {
        boolean hasApiKey = credentials != null && credentials.hasApiKey();
        return new PeySettingsView(hasApiKey, hasApiKey ? credentials.apiKey().hint() : null,
                credentials != null && credentials.hasWebhookSecret(),
                credentials == null ? null : WEBHOOK_PATH_PREFIX + credentials.webhookKey(),
                account == null ? null : account.peyAccountRef(), account == null ? null : account.cashBankAccountId(),
                account != null && account.active(), canActivate(credentials, account),
                credentials == null ? null : credentials.connectionVerifiedAt(),
                credentials == null ? null : credentials.webhookVerifiedAt());
    }
}
