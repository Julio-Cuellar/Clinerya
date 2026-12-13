package com.jclinical.payments.domain.settings;

import com.jclinical.core.payments.CodiBankAccountsPort.BankAccount;
import com.jclinical.core.security.ClinicAccessDeniedException;

import java.util.List;
import java.util.UUID;

/**
 * Configura Pey en la clínica indicada. Todas las operaciones requieren permiso de administrar integraciones
 * y lanzan {@link ClinicAccessDeniedException} si el usuario carece de él.
 */
public interface ManagePeySettingsUseCase {

    /** Lee la configuración actual, con verificaciones en UTC. */
    PeySettingsView getSettings(UUID actingUserId, UUID clinicId);

    /** Sustituye los secretos presentes y registra el cambio. Un reintento agrega otra entrada de auditoría. */
    PeySettingsView updateCredentials(UUID actingUserId, UUID clinicId, Credentials credentials);

    /** Guarda la cuenta y registra el cambio. Un reintento agrega otra entrada de auditoría. */
    PeySettingsView updateAccount(UUID actingUserId, UUID clinicId, AccountSettings account);

    /** Borra el secreto elegido y registra la solicitud, incluso si el valor ya estaba ausente. */
    PeySettingsView removeSecret(UUID actingUserId, UUID clinicId, SecretKind kind);

    /** Genera una nueva URL de webhook en cada llamada, invalida la anterior y registra el cambio. */
    PeySettingsView rotateWebhookKey(UUID actingUserId, UUID clinicId);

    /** Comprueba la API key contra Pey y registra el intento. Si se confirma, actualiza la verificación en UTC. */
    ConnectionTestResult testConnection(UUID actingUserId, UUID clinicId);

    /** Lista las cuentas bancarias elegibles de la clínica. Solo lectura. */
    List<BankAccount> listBankAccounts(UUID actingUserId, UUID clinicId);

    /** Entrada de solo escritura. El campo nulo conserva el valor almacenado. */
    record Credentials(String apiKey, String webhookSecret) {
        @Override
        public String toString() {
            return "PeySettingsCredentials[redacted]";
        }
    }

    /** Cuenta de Pey opcional, cuenta bancaria de Contabilidad y estado deseado. */
    record AccountSettings(String peyAccountRef, UUID cashBankAccountId, boolean active) {}

    /** Secreto que debe eliminarse. */
    enum SecretKind { API_KEY, WEBHOOK_SECRET }
}
