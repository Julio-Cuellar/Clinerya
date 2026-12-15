package com.jclinical.payments.infra.pey;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import com.jclinical.payments.domain.account.PeyAccountNotConfiguredException;
import com.jclinical.payments.domain.account.PeyCredentials;
import com.jclinical.payments.domain.pey.PeyChargeLookupResult;
import com.jclinical.payments.domain.pey.PeyChargeMode;
import com.jclinical.payments.domain.pey.PeyClient;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.secret.PeyApiKey;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class ClinicPeyClientProviderTest {
    private static final UUID CLINIC_A = UUID.randomUUID();
    private static final UUID CLINIC_B = UUID.randomUUID();
    private static final String KEY_A = "pey_test_clinic_a";
    private static final String KEY_B = "pey_test_clinic_b";
    private static final String ROTATED_KEY_A = "pey_test_clinic_a_rotated";

    private final ClinicPeyCredentialsPort credentials = mock(ClinicPeyCredentialsPort.class);
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PeyClientConfiguration.class)
            .withBean(ClinicPeyCredentialsPort.class, () -> credentials)
            .withBean(ObjectMapper.class, ObjectMapper::new);

    private HttpServer server;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
                exchange.sendResponseHeaders(404, -1);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void sendsEachClinicsKeyAndPicksUpRotationWithoutRestart(CapturedOutput output) {
        when(credentials.findByClinic(CLINIC_A)).thenReturn(withKey(CLINIC_A, KEY_A));
        when(credentials.findByClinic(CLINIC_B)).thenReturn(withKey(CLINIC_B, KEY_B));
        withBaseUrl().run(context -> {
            assertThat(context).hasSingleBean(PeyClientProvider.class).doesNotHaveBean(PeyClient.class);
            PeyClientProvider provider = context.getBean(PeyClientProvider.class);

            PeyClient clientA = provider.forClinic(CLINIC_A);
            PeyClient clientB = provider.forClinic(CLINIC_B);
            assertThat(provider.forClinic(CLINIC_A)).isSameAs(clientA);
            lookup(clientA);
            lookup(clientB);

            when(credentials.findByClinic(CLINIC_A)).thenReturn(withKey(CLINIC_A, ROTATED_KEY_A));
            lookup(provider.forClinic(CLINIC_A));
            assertThat(provider.forClinic(CLINIC_B)).isSameAs(clientB);
            assertThat(authorizations).containsExactly("Bearer " + KEY_A, "Bearer " + KEY_B, "Bearer " + ROTATED_KEY_A);
        });
        assertThat(output.getAll()).doesNotContain(KEY_A, KEY_B, ROTATED_KEY_A);
    }

    @Test
    void absentOrDeletedApiKeyCannotUseTheCachedClientOrMakeARequest() {
        when(credentials.findByClinic(CLINIC_A)).thenReturn(withKey(CLINIC_A, KEY_A));
        withBaseUrl().run(context -> {
            PeyClientProvider provider = context.getBean(PeyClientProvider.class);
            PeyClient cached = provider.forClinic(CLINIC_A);

            when(credentials.findByClinic(CLINIC_A))
                    .thenReturn(Optional.of(PeyCredentials.empty(CLINIC_A, "test-webhook-key")));

            PeyAccountNotConfiguredException absent = catchThrowableOfType(PeyAccountNotConfiguredException.class,
                    () -> provider.forClinic(CLINIC_B));
            PeyAccountNotConfiguredException deleted = catchThrowableOfType(PeyAccountNotConfiguredException.class,
                    () -> provider.forClinic(CLINIC_A).getCharge("test_charge", PeyChargeMode.PUSH));
            assertThat(absent.clinicId()).isEqualTo(CLINIC_B);
            assertThat(deleted.clinicId()).isEqualTo(CLINIC_A);
            assertThat(deleted).hasStackTraceContaining("no tiene una cuenta de Pey activa");
            assertThat(deleted.toString()).doesNotContain(KEY_A);
            assertThat(authorizations).isEmpty();

            when(credentials.findByClinic(CLINIC_A)).thenReturn(withKey(CLINIC_A, KEY_A));
            assertThat(provider.forClinic(CLINIC_A)).isNotSameAs(cached);
        });
    }

    @Test
    void invalidateEvictsOnlyTheSpecifiedClinic() {
        when(credentials.findByClinic(CLINIC_A)).thenReturn(withKey(CLINIC_A, KEY_A));
        when(credentials.findByClinic(CLINIC_B)).thenReturn(withKey(CLINIC_B, KEY_B));
        withBaseUrl().run(context -> {
            PeyClientProvider provider = context.getBean(PeyClientProvider.class);
            PeyClient clientA = provider.forClinic(CLINIC_A);
            PeyClient clientB = provider.forClinic(CLINIC_B);

            provider.invalidate(CLINIC_A);

            assertThat(provider.forClinic(CLINIC_A)).isNotSameAs(clientA);
            assertThat(provider.forClinic(CLINIC_B)).isSameAs(clientB);
        });
    }

    @Test
    void failsToStartWithoutABaseUrlInsteadOfCallingAnUnknownHost() {
        // application.yml siempre aporta app.payments.pey.base-url; sin ella no debe arrancar a medias.
        runner.run(context -> assertThat(context).hasFailed());
    }

    private ApplicationContextRunner withBaseUrl() {
        return runner.withPropertyValues("app.payments.pey.base-url=http://127.0.0.1:" + server.getAddress().getPort());
    }

    private static Optional<PeyCredentials> withKey(UUID clinicId, String key) {
        return Optional.of(new PeyCredentials(clinicId, PeyApiKey.of(key), null, "test-webhook-key", null, null));
    }

    private static void lookup(PeyClient client) {
        assertThat(client.getCharge("test_charge", PeyChargeMode.PUSH))
                .isInstanceOf(PeyChargeLookupResult.ConclusiveNotFound.class);
    }
}
