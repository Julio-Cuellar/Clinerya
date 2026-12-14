package com.jclinical.payments.infra.pey;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.pey.*;
import com.jclinical.payments.domain.secret.PeyApiKey;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class HttpPeyClientTest {
    private static final String SECRET = "integration-secret-never-log";
    private HttpServer server;
    private String base;
    private final List<String> idempotencyKeys = java.util.Collections.synchronizedList(new ArrayList<>());
    private final Map<String, String> duplicateResponses = new ConcurrentHashMap<>();
    private final AtomicInteger calls = new AtomicInteger();
    private Logger root;
    private Level previousLevel;
    private ListAppender<ILoggingEvent> logs;
    private java.util.concurrent.ExecutorService executor;

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = java.util.concurrent.Executors.newCachedThreadPool();
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
        root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        previousLevel = root.getLevel(); root.setLevel(Level.DEBUG);
        logs = new ListAppender<>(); logs.setContext((LoggerContext) LoggerFactory.getILoggerFactory()); logs.start(); root.addAppender(logs);
    }
    @AfterEach void stop() { root.detachAppender(logs); root.setLevel(previousLevel); server.stop(0); executor.shutdownNow(); }

    @Test void convertsCentAmountsAndUsesTheIntentIdempotencyKey() {
        HttpPeyClient client = client(Duration.ofSeconds(2));
        PeyChargeRequest oneCentRequest = request(1);
        PeyChargeRequest tenThousandRequest = request(1_000_050);
        PeyChargeResult oneCent = client.createCharge(oneCentRequest);
        PeyChargeResult tenThousand = client.createCharge(tenThousandRequest);
        assertEquals(1L, ((PeyChargeResult.Accepted) oneCent).charge().amountCents());
        assertEquals(1_000_050L, ((PeyChargeResult.Accepted) tenThousand).charge().amountCents());
        assertTrue(idempotencyKeys.contains(oneCentRequest.idempotencyKey()));
    }

    @Test void definitivelyRejects4xxAndTreatsServerFailureAsUnknown() {
        assertInstanceOf(PeyChargeResult.Rejected.class, client(Duration.ofSeconds(2)).createCharge(request(101)));
        assertInstanceOf(PeyChargeResult.Unknown.class, client(Duration.ofSeconds(2)).createCharge(request(102)));
    }

    @Test void timeoutAndInvalidJsonAreUnknownWithoutBlindRetry() {
        HttpPeyClient client = client(Duration.ofMillis(100));
        int before = calls.get();
        assertInstanceOf(PeyChargeResult.Unknown.class, client.createCharge(request(103)));
        assertEquals(before + 1, calls.get());
        assertInstanceOf(PeyChargeResult.Unknown.class, client.createCharge(request(104)));
    }

    @Test void repeatedIntentKeyIsStableAndDoesNotCreateAnotherChargeAtServer() {
        HttpPeyClient client = client(Duration.ofSeconds(2));
        PeyChargeRequest request = request(100);
        PeyCharge first = ((PeyChargeResult.Accepted) client.createCharge(request)).charge();
        PeyCharge second = ((PeyChargeResult.Accepted) client.createCharge(request)).charge();
        assertEquals(first, second);
        assertEquals(2, idempotencyKeys.stream().filter(request.idempotencyKey()::equals).count());
        assertEquals(1, duplicateResponses.size());
    }

    @Test void lookupDoesNotClaim404IsConclusiveAndSecretNeverAppearsInDebugLogs() {
        HttpPeyClient client = client(Duration.ofSeconds(2));
        assertInstanceOf(PeyChargeLookupResult.Inconclusive.class, client.getCharge("intent-missing"));
        assertTrue(logs.list.stream().noneMatch(event -> event.getFormattedMessage().contains(SECRET)));
        assertFalse(client.toString().contains(SECRET));
    }

    private HttpPeyClient client(Duration total) {
        return new HttpPeyClient(java.net.URI.create(base), PeyApiKey.of(SECRET), PeyApiAssumptions.provisional(),
                new ObjectMapper(), Duration.ofMillis(500), Duration.ofSeconds(2), total);
    }
    private static PeyChargeRequest request(long cents) { return new PeyChargeRequest(UUID.randomUUID(), cents, PeyChargeMode.QR); }

    private void handle(HttpExchange exchange) throws IOException {
        calls.incrementAndGet();
        String path = exchange.getRequestURI().getPath();
        if (path.startsWith("/charges/by-reference/")) { reply(exchange, 404, "{}"); return; }
        String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
        idempotencyKeys.add(key);
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        var json = new ObjectMapper().readTree(body);
        String amount = new java.math.BigDecimal(json.get("amount").asText()).setScale(2).toPlainString();
        if (amount.equals("0.01") || amount.equals("1.00") || amount.equals("10000.50")) {
            String response = duplicateResponses.computeIfAbsent(key, ignored -> "{\"reference\":\"" + json.get("reference").asText()
                    + "\",\"chargeId\":\"charge-stable\",\"amount\":" + amount + ",\"expiresAt\":\"2030-01-01T00:00:00Z\"}");
            reply(exchange, 200, response); return;
        }
        if (amount.equals("1.01")) { reply(exchange, 422, "{}"); return; }
        if (amount.equals("1.02")) { reply(exchange, 503, "{}"); return; }
        if (amount.equals("1.03")) { try { Thread.sleep(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } reply(exchange, 200, "{}"); return; }
        if (amount.equals("1.04")) { reply(exchange, 200, "not-json"); return; }
        reply(exchange, 500, "{}");
    }
    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
