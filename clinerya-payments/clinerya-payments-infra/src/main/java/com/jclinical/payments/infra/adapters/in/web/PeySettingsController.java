package com.jclinical.payments.infra.adapters.in.web;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.jclinical.core.payments.CodiBankAccountsPort.BankAccount;
import com.jclinical.payments.domain.account.DuplicatePeyApiKeyException;
import com.jclinical.payments.domain.settings.ConnectionTestResult;
import com.jclinical.payments.domain.settings.ManagePeySettingsUseCase;
import com.jclinical.payments.domain.settings.ManagePeySettingsUseCase.AccountSettings;
import com.jclinical.payments.domain.settings.ManagePeySettingsUseCase.Credentials;
import com.jclinical.payments.domain.settings.ManagePeySettingsUseCase.SecretKind;
import com.jclinical.payments.domain.settings.PeySettingsView;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.security.Principal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** API de configuración de Pey por clínica. Los secretos solo se reciben al guardar credenciales. */
@RestController
@RequestMapping("/api/v1/clinics/{clinicId}/payments/pey/settings")
public class PeySettingsController {

    private final ManagePeySettingsUseCase settings;
    private final ActingUserResolver users;
    private final ObjectReader json;

    /** Usa el principal autenticado y el caso de uso que aplica los permisos de la clínica. */
    public PeySettingsController(ManagePeySettingsUseCase settings, ActingUserResolver users, ObjectMapper mapper) {
        this.settings = settings;
        this.users = users;
        this.json = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    /** Lee la configuración, con fechas de verificación en UTC. */
    @GetMapping({"", "/"})
    public SettingsResponse get(@PathVariable UUID clinicId, Principal principal) {
        return new SettingsResponse(settings.getSettings(users.resolve(principal), clinicId));
    }

    /** Sustituye los secretos presentes en el cuerpo y registra el cambio. */
    @PutMapping(path = "/credentials", consumes = MediaType.APPLICATION_JSON_VALUE)
    public SettingsResponse updateCredentials(@PathVariable UUID clinicId, Principal principal, InputStream body) {
        JsonNode request = readObject(body);
        var input = new Credentials(optionalString(request, "apiKey"), optionalString(request, "webhookSecret"));
        return new SettingsResponse(settings.updateCredentials(users.resolve(principal), clinicId, input));
    }

    /** Selecciona la cuenta bancaria CoDi y guarda el estado de activación solicitado. */
    @PutMapping(path = "/account", consumes = MediaType.APPLICATION_JSON_VALUE)
    public SettingsResponse updateAccount(@PathVariable UUID clinicId, Principal principal, InputStream body) {
        JsonNode request = readObject(body);
        JsonNode active = request.path("active");
        if (!active.isBoolean()) {
            throw new IllegalArgumentException("Indica si deseas activar Pey.");
        }
        var input = new AccountSettings(optionalString(request, "peyAccountRef"), bankAccountId(request),
                active.booleanValue());
        return new SettingsResponse(settings.updateAccount(users.resolve(principal), clinicId, input));
    }

    /** Borra el secreto solicitado y registra la operación. */
    @DeleteMapping("/secrets/{kind}")
    public SettingsResponse removeSecret(@PathVariable UUID clinicId, @PathVariable SecretKind kind, Principal principal) {
        return new SettingsResponse(settings.removeSecret(users.resolve(principal), clinicId, kind));
    }

    /** Genera una URL de webhook nueva e invalida la anterior. */
    @PostMapping("/webhook-key")
    public SettingsResponse rotateWebhookKey(@PathVariable UUID clinicId, Principal principal) {
        return new SettingsResponse(settings.rotateWebhookKey(users.resolve(principal), clinicId));
    }

    /** Comprueba la API key con una consulta de solo lectura. Cada intento queda auditado. */
    @PostMapping("/test-connection")
    public ConnectionTestResult testConnection(@PathVariable UUID clinicId, Principal principal) {
        return settings.testConnection(users.resolve(principal), clinicId);
    }

    /** Lista las cuentas de la clínica elegibles para CoDi. */
    @GetMapping("/bank-accounts")
    public List<BankAccount> listBankAccounts(@PathVariable UUID clinicId, Principal principal) {
        return settings.listBankAccounts(users.resolve(principal), clinicId);
    }

    @ExceptionHandler(DuplicatePeyApiKeyException.class)
    ResponseEntity<ConflictResponse> duplicateKey() {
        return conflict("Esa API key de Pey ya está registrada en otra clínica.");
    }

    @ExceptionHandler(ConcurrencyFailureException.class)
    ResponseEntity<ConflictResponse> concurrentChange() {
        return conflict("La configuración cambió al mismo tiempo. Vuelve a cargarla e intenta de nuevo.");
    }

    private static ResponseEntity<ConflictResponse> conflict(String message) {
        HttpStatus status = HttpStatus.CONFLICT;
        return ResponseEntity.status(status).body(new ConflictResponse(LocalDateTime.now(), status.value(),
                status.getReasonPhrase(), message));
    }

    private JsonNode readObject(InputStream body) {
        // El cuerpo puede contener secretos en texto claro. Los errores del parser pueden incluir la entrada.
        try {
            JsonNode request = json.readTree(body);
            if (request != null && request.isObject()) {
                return request;
            }
        } catch (IOException ignored) {
            throw invalidBody();
        }
        throw invalidBody();
    }

    private static String optionalString(JsonNode request, String field) {
        JsonNode value = request.path(field);
        if (value.isMissingNode() || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw invalidBody();
        }
        return value.textValue();
    }

    private static UUID bankAccountId(JsonNode request) {
        String id = optionalString(request, "cashBankAccountId");
        if (id == null) {
            return null;
        }
        try {
            return UUID.fromString(id);
        } catch (IllegalArgumentException invalidId) {
            throw new IllegalArgumentException("El identificador de la cuenta bancaria no es válido.");
        }
    }

    private static IllegalArgumentException invalidBody() {
        return new IllegalArgumentException("El cuerpo de la solicitud no es válido.");
    }

    private record ConflictResponse(LocalDateTime timestamp, int status, String error, String message) {}

    /** Vista HTTP de Pey, con verificaciones ISO-8601 en UTC y campos opcionales explícitos. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record SettingsResponse(boolean hasApiKey, String apiKeyHint, boolean hasWebhookSecret, String webhookPath,
                                   String peyAccountRef, UUID cashBankAccountId, boolean active, boolean canActivate,
                                   @JsonFormat(shape = JsonFormat.Shape.STRING) Instant connectionVerifiedAt,
                                   @JsonFormat(shape = JsonFormat.Shape.STRING) Instant webhookVerifiedAt) {

        private SettingsResponse(PeySettingsView view) {
            this(view.hasApiKey(), view.apiKeyHint(), view.hasWebhookSecret(), view.webhookPath(),
                    view.peyAccountRef(), view.cashBankAccountId(), view.active(), view.canActivate(),
                    view.connectionVerifiedAt(), view.webhookVerifiedAt());
        }

        @Override
        public String toString() {
            return "PeySettingsResponse[hasApiKey=" + hasApiKey + ", hasWebhookSecret=" + hasWebhookSecret
                    + ", active=" + active + ", canActivate=" + canActivate + "]";
        }
    }

    /** Traduce el principal autenticado a su identificador de usuario, o a nulo si no se puede resolver. */
    @FunctionalInterface
    public interface ActingUserResolver {

        /** Resuelve la identidad sin registrar el nombre del principal. */
        UUID resolve(Principal principal);
    }
}
