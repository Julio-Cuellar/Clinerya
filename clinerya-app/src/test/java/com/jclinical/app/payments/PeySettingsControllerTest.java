package com.jclinical.app.payments;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.core.payments.CodiBankAccountsPort.BankAccount;
import com.jclinical.payments.domain.account.ClinicPeyAccount;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import com.jclinical.payments.domain.account.DuplicatePeyApiKeyException;
import com.jclinical.payments.domain.account.PeyCredentials;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.secret.PeyApiKey;
import com.jclinical.payments.domain.settings.PeyConnectionCheckPort;
import com.jclinical.payments.domain.settings.PeySettingsAuditPort;
import com.jclinical.payments.domain.settings.PeySettingsService;
import com.jclinical.payments.infra.adapters.in.web.PeySettingsController;
import com.jclinical.users.infra.adapters.in.web.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(OutputCaptureExtension.class)
class PeySettingsControllerTest {

    private static final UUID CLINIC = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID BANK = UUID.randomUUID();
    private static final String BASE = "/api/v1/clinics/" + CLINIC + "/payments/pey/settings";
    private static final String KEY = "pey_test_http_ab12";
    private static final String SECRET = "whsec_cGV5IHRlc3Qgc2VjcmV0";
    private static final String INVALID_SECRET = "whsec_pey_test_***";
    private static final String DUPLICATE_KEY = "pey_test_duplicate";
    private static final String WEBHOOK = "/api/v1/public/payments/pey/webhook/";
    private static final Instant NOW = Instant.parse("2026-12-14T12:00:00Z");

    private final AtomicReference<PeyCredentials> credentials = new AtomicReference<>();
    private final AtomicReference<ClinicPeyAccount> account = new AtomicReference<>();
    private boolean manages = true;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var credentialRepo = mock(ClinicPeyCredentialsPort.class);
        when(credentialRepo.findByClinic(CLINIC)).thenAnswer(call -> Optional.ofNullable(credentials.get()));
        doAnswer(call -> {
            PeyCredentials updated = call.getArgument(0);
            if (PeyApiKey.of(DUPLICATE_KEY).equals(updated.apiKey())) {
                throw new DuplicatePeyApiKeyException();
            }
            credentials.set(updated);
            return null;
        }).when(credentialRepo).save(any(), eq(USER));
        doAnswer(call -> {
            PeyCredentials c = credentials.get();
            credentials.set(new PeyCredentials(CLINIC, c.apiKey(), c.webhookSecret(), c.webhookKey(),
                    call.getArgument(1), c.webhookVerifiedAt()));
            return null;
        }).when(credentialRepo).markConnectionVerified(eq(CLINIC), any());

        var accountRepo = mock(ClinicPeyAccountPort.class);
        when(accountRepo.findByClinic(CLINIC)).thenAnswer(call -> Optional.ofNullable(account.get()));
        doAnswer(call -> {
            account.set(call.getArgument(0));
            return null;
        }).when(accountRepo).save(any());

        var keys = List.of("a".repeat(43), "b".repeat(43)).iterator();
        var settings = new PeySettingsService(credentialRepo, accountRepo, mock(PeyClientProvider.class),
                mock(PeySettingsAuditPort.class), apiKey -> PeyConnectionCheckPort.Status.OK,
                (user, clinic) -> manages && USER.equals(user) && CLINIC.equals(clinic),
                clinic -> List.of(new BankAccount(BANK, "Cuenta de prueba")),
                keys::next, Clock.fixed(NOW, ZoneOffset.UTC));
        mvc = MockMvcBuilders.standaloneSetup(new PeySettingsController(settings,
                        principal -> principal == null ? null : USER, new ObjectMapper()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void routesAndFullViewHonourTheContractWithoutRevealingSecrets(CapturedOutput logs) throws Exception {
        call(get(BASE)).andExpect(status().isOk()).andExpect(content().json("""
            {"hasApiKey":false,"apiKeyHint":null,"hasWebhookSecret":false,"webhookPath":null,
             "peyAccountRef":null,"cashBankAccountId":null,"active":false,"canActivate":false,
             "connectionVerifiedAt":null,"webhookVerifiedAt":null}
            """, true));
        call(get(BASE + "/")).andExpect(status().isOk());
        call(post(BASE + "/test-connection")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NOT_CONFIGURED")).andExpect(jsonPath("$.message").isString());
        call(get(BASE + "/bank-accounts")).andExpect(status().isOk()).andExpect(content().json(
                "[{\"id\":\"" + BANK + "\",\"name\":\"Cuenta de prueba\"}]", true));
        call(credentials(KEY, SECRET)).andExpect(status().isOk())
                .andExpect(jsonPath("$.webhookPath").value(WEBHOOK + "a".repeat(43)))
                .andExpect(jsonPath("$.apiKeyHint").value("****ab12"));
        call(account(true)).andExpect(status().isOk()).andExpect(jsonPath("$.canActivate").value(true))
                .andExpect(jsonPath("$.active").value(true));
        call(post(BASE + "/test-connection")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OK"));
        call(get(BASE)).andExpect(status().isOk()).andExpect(content().json("""
            {"hasApiKey":true,"apiKeyHint":"****ab12","hasWebhookSecret":true,"webhookPath":"%s",
             "peyAccountRef":null,"cashBankAccountId":"%s","active":true,"canActivate":true,
             "connectionVerifiedAt":"%s","webhookVerifiedAt":null}
            """.formatted(WEBHOOK + "a".repeat(43), BANK, NOW), true));
        call(post(BASE + "/webhook-key")).andExpect(status().isOk())
                .andExpect(jsonPath("$.webhookPath").value(WEBHOOK + "b".repeat(43)));
        call(delete(BASE + "/secrets/API_KEY")).andExpect(status().isOk())
                .andExpect(jsonPath("$.hasApiKey").value(false)).andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.connectionVerifiedAt").doesNotExist());
        call(delete(BASE + "/secrets/WEBHOOK_SECRET")).andExpect(status().isOk())
                .andExpect(jsonPath("$.hasWebhookSecret").value(false));
        assertNoSecrets(logs.getAll());
    }

    @Test
    void badInputAndDuplicateAreSanitised(CapturedOutput logs) throws Exception {
        call(credentials(KEY, INVALID_SECRET)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        "El secreto del webhook no es válido: debe ser el valor whsec_… que muestra Pey"));
        call(credentials(DUPLICATE_KEY, SECRET)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409)).andExpect(jsonPath("$.message").isString());
        call(account(true)).andExpect(status().isBadRequest());
        call(json(put(BASE + "/account"), "{\"active\":true}")).andExpect(status().isBadRequest());
        call(json(put(BASE + "/account"), "{\"cashBankAccountId\":\"" + BANK + "\"}"))
                .andExpect(status().isBadRequest());
        call(json(put(BASE + "/credentials"), "{\"apiKey\":\"" + KEY + "\",\"webhookSecret\":" + SECRET + "}"))
                .andExpect(status().isBadRequest());
        call(json(put(BASE + "/credentials"), "{\"apiKey\":123}")).andExpect(status().isBadRequest());
        call(json(put(BASE + "/credentials"), "null")).andExpect(status().isBadRequest());
        call(json(put(BASE + "/credentials"), "{} {}")).andExpect(status().isBadRequest());
        call(delete(BASE + "/secrets/UNKNOWN")).andExpect(status().isBadRequest());
        assertNoSecrets(logs.getAll());
    }

    @Test
    void allRoutesRejectLackOfPermissionWithTheProjectErrorFormat(CapturedOutput logs) throws Exception {
        manages = false;
        for (var request : List.of(get(BASE), credentials(KEY, SECRET), account(true), delete(BASE + "/secrets/API_KEY"),
                post(BASE + "/webhook-key"), post(BASE + "/test-connection"), get(BASE + "/bank-accounts"))) {
            call(request).andExpect(status().isForbidden()).andExpect(jsonPath("$.status").value(403))
                    .andExpect(jsonPath("$.error").value("Forbidden")).andExpect(jsonPath("$.message").isString())
                    .andExpect(jsonPath("$.timestamp").exists());
        }
        assertNoSecrets(logs.getAll());
    }

    private ResultActions call(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.principal(() -> "pey-settings@example.test"))
                .andExpect(result -> assertNoSecrets(result.getResponse().getContentAsString()));
    }

    private static MockHttpServletRequestBuilder credentials(String apiKey, String webhookSecret) {
        return json(put(BASE + "/credentials"), """
            {"apiKey":"%s","webhookSecret":"%s"}
            """.formatted(apiKey, webhookSecret));
    }

    private static MockHttpServletRequestBuilder account(boolean active) {
        return json(put(BASE + "/account"), """
            {"cashBankAccountId":"%s","active":%b}
            """.formatted(BANK, active));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static void assertNoSecrets(String text) {
        assertThat(text).doesNotContain(KEY, SECRET, DUPLICATE_KEY, INVALID_SECRET);
    }
}
