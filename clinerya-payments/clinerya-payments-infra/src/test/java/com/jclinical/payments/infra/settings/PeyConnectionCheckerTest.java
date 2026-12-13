package com.jclinical.payments.infra.settings;

import com.jclinical.payments.domain.secret.PeyApiKey;
import com.jclinical.payments.domain.settings.PeyConnectionCheckPort.Status;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class PeyConnectionCheckerTest {

    private static final String TEST_KEY = "pey_test_connection_only";
    private final AtomicReference<String> method = new AtomicReference<>();
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> auth = new AtomicReference<>();
    private HttpServer server;

    @BeforeEach
    void startLocalServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    }

    @AfterEach
    void stopLocalServer() {
        server.stop(0);
    }

    @ParameterizedTest
    @CsvSource({"200,OK", "404,OK", "401,INVALID_KEY", "403,INVALID_KEY", "500,UNREACHABLE", "429,UNREACHABLE",
            "302,UNREACHABLE", "204,UNREACHABLE"})
    void classifiesOnlyByStatusAndNeverReadsOrLogsAProviderEcho(int status, Status expected, CapturedOutput logs) {
        server.createContext("/pey/transaction/", exchange -> {
            try (exchange) {
                method.set(exchange.getRequestMethod());
                path.set(exchange.getRequestURI().toString());
                auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                exchange.getResponseHeaders().set("Location", "/redirect-target");
                if (status == 204) {
                    exchange.sendResponseHeaders(status, -1);
                } else {
                    byte[] body = TEST_KEY.getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(status, body.length);
                    exchange.getResponseBody().write(body);
                }
            }
        });
        server.createContext("/redirect-target", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, -1);
            }
        });
        server.start();

        assertThat(checker().check(PeyApiKey.of(TEST_KEY))).isEqualTo(expected);
        assertThat(method.get()).isEqualTo("GET");
        assertThat(path.get()).matches("/pey/transaction/[A-Za-z0-9]{26}");
        assertThat(auth.get()).isEqualTo("Bearer " + TEST_KEY);
        assertThat(logs.getAll()).doesNotContain(TEST_KEY);
    }

    @Test
    void aDroppedConnectionIsUnreachable(CapturedOutput logs) {
        server.createContext("/pey/transaction/", exchange -> exchange.close());
        server.start();
        assertThat(checker().check(PeyApiKey.of(TEST_KEY))).isEqualTo(Status.UNREACHABLE);
        assertThat(logs.getAll()).doesNotContain(TEST_KEY);
    }

    private PeyConnectionChecker checker() {
        return new PeyConnectionChecker("http://127.0.0.1:" + server.getAddress().getPort() + "/pey/");
    }
}
