package com.jclinical.payments.infra.pey;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import com.jclinical.payments.domain.account.PeyCredentials;
import com.jclinical.payments.domain.pey.PeyChargeMode;
import com.jclinical.payments.domain.pey.PeyChargeRequest;
import com.jclinical.payments.domain.pey.PeyChargeResult;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.secret.PeyApiKey;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PeyClientConfigurationTest {

    @Test
    void defaultsUseTheApprovedConnectionReadAndTotalTimeouts() throws Exception {
        var parameters = PeyClientConfiguration.class.getDeclaredMethod("peyClientProvider", String.class,
                long.class, long.class, long.class, ClinicPeyCredentialsPort.class, ObjectMapper.class,
                ObjectProvider.class).getParameters();

        assertThat(parameters[1].getAnnotation(Value.class).value()).isEqualTo("${app.payments.pey.connect-timeout-ms:3000}");
        assertThat(parameters[2].getAnnotation(Value.class).value()).isEqualTo("${app.payments.pey.read-timeout-ms:55000}");
        assertThat(parameters[3].getAnnotation(Value.class).value()).isEqualTo("${app.payments.pey.total-timeout-ms:60000}");
    }

    @Test
    void defaultTimeoutsAllowPeyToReturnAChargeAfterFiveSeconds() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/codi/qr", exchange -> {
            try {
                Thread.sleep(5_500);
                byte[] body = "{\"id\":\"SLOW-QR\",\"qrString\":\"fake-codi-payload\"}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(201, body.length);
                exchange.getResponseBody().write(body);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            UUID clinicId = UUID.randomUUID();
            ClinicPeyCredentialsPort credentials = mock(ClinicPeyCredentialsPort.class);
            when(credentials.findByClinic(clinicId)).thenReturn(Optional.of(new PeyCredentials(clinicId,
                    PeyApiKey.of("pey_test_slow_response"), null, "webhook-key", Instant.EPOCH, null)));

            new ApplicationContextRunner().withUserConfiguration(PeyClientConfiguration.class)
                    .withBean(ClinicPeyCredentialsPort.class, () -> credentials)
                    .withBean(ObjectMapper.class, ObjectMapper::new)
                    .withPropertyValues("app.payments.pey.base-url=http://127.0.0.1:" + server.getAddress().getPort())
                    .run(context -> {
                        PeyClientProvider clients = context.getBean(PeyClientProvider.class);
                        PeyChargeResult result = clients.forClinic(clinicId).createCharge(new PeyChargeRequest(
                                UUID.randomUUID(), 100, PeyChargeMode.QR, null, "Anticipo", 600, null));
                        assertThat(result).isInstanceOf(PeyChargeResult.Accepted.class);
                        assertThat(((PeyChargeResult.Accepted) result).charge().chargeId()).isEqualTo("SLOW-QR");
                    });
        } finally {
            server.stop(0);
        }
    }
}
