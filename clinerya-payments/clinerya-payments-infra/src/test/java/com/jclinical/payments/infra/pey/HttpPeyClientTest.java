package com.jclinical.payments.infra.pey;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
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
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

/** Servidor local que imita la especificación OpenAPI de Pey (2026-10-20). Nunca se llama a Pey real. */
class HttpPeyClientTest {
    private static final String SECRET = "integration-secret-never-log";
    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();

    private record Seen(String method, String rawPath, String query, String authorization, String contentType, String body) { }

    private HttpServer server;
    private ExecutorService executor;
    private String base;
    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private final List<PeyCallEvidence> evidence = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile String responseBody = "{}";
    private volatile long delayMs = 0;
    /** Respuestas por página para GET con nextToken: clave = valor de nextToken ("" = primera). */
    private final java.util.Map<String, String> pages = new java.util.concurrent.ConcurrentHashMap<>();
    private Logger root;
    private Level previousLevel;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
        root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        previousLevel = root.getLevel();
        root.setLevel(Level.DEBUG);
        logs = new ListAppender<>();
        logs.setContext((LoggerContext) LoggerFactory.getILoggerFactory());
        logs.start();
        root.addAppender(logs);
    }

    @AfterEach void stop() {
        root.detachAppender(logs);
        root.setLevel(previousLevel);
        server.stop(0);
        executor.shutdownNow();
    }

    // ---------- emisión QR ----------

    @Test void qrSuccessSendsRealContractAndReturnsChargeIdAndQrString() throws Exception {
        status = 201;
        responseBody = "{\"id\":\"AB12CD34EF\",\"qrString\":\"{\\\"IDC\\\":\\\"AB12CD34EF\\\"}\"}";
        UUID intent = UUID.randomUUID();
        PeyChargeResult result = client(Duration.ofSeconds(2)).createCharge(
                new PeyChargeRequest(intent, 15000, PeyChargeMode.QR, "01BANKACCOUNT", "Consulta general", 600, null));

        PeyChargeResult.Accepted accepted = assertInstanceOf(PeyChargeResult.Accepted.class, result);
        PeyCharge charge = accepted.charge();
        assertEquals("AB12CD34EF", charge.chargeId());
        assertEquals("{\"IDC\":\"AB12CD34EF\"}", charge.qrPayload());
        assertEquals(intent.toString(), charge.reference());
        assertEquals(15000L, charge.amountCents());
        assertEquals(NOW.plusSeconds(600), charge.expiresAt());

        assertEquals(1, seen.size());
        Seen call = seen.get(0);
        assertEquals("POST", call.method());
        assertEquals("/codi/qr", call.rawPath());
        assertEquals("Bearer " + SECRET, call.authorization());
        assertTrue(call.contentType().startsWith("application/json"));
        JsonNode body = JSON.readTree(call.body());
        assertEquals(new java.math.BigDecimal("150"), body.get("amount").decimalValue());
        assertEquals("01BANKACCOUNT", body.get("bankAccountId").asText());
        assertEquals("Consulta general", body.get("concept").asText());
        assertEquals(600, body.get("expiration").asInt());
        assertEquals(intent.toString(), body.get("metadata").get("intentId").asText());
        assertFalse(body.has("numRef"));
        assertFalse(body.get("generateImage").asBoolean());
        assertFalse(body.has("phoneNumber"));
        assertFalse(call.body().contains("Idempotency"));
    }

    /** PNG 1x1 válido (firma + IHDR + IDAT + IEND). */
    private static final String PNG_B64 =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==";

    private PeyCharge qrCharge(String qrImageJson) {
        status = 201;
        responseBody = "{\"id\":\"AB12CD34EF\",\"qrString\":\"q\"" + qrImageJson + "}";
        PeyChargeResult result = client(Duration.ofSeconds(2)).createCharge(
                new PeyChargeRequest(UUID.randomUUID(), 15000, PeyChargeMode.QR, "01BANK", "Consulta", 600, null));
        return assertInstanceOf(PeyChargeResult.Accepted.class, result).charge();
    }

    @Test void qrKeepsTheDecodedPngImageWhenPeyReturnsIt() {
        PeyCharge charge = qrCharge(",\"qrImage\":\"" + PNG_B64 + "\"");

        assertArrayEquals(java.util.Base64.getDecoder().decode(PNG_B64), charge.qrImagePng());
        assertEquals("q", charge.qrPayload());
    }

    @Test void aMissingOrNullImageIsRenderedLocallyFromQrString() {
        assertNotNull(qrCharge("").qrImagePng());
        assertNotNull(qrCharge(",\"qrImage\":null").qrImagePng());
    }

    @Test void anInvalidImageNeverFailsTheChargeThatPeyAlreadyCreated() {
        String notPng = java.util.Base64.getEncoder().encodeToString("<html>no es png</html>".getBytes(StandardCharsets.UTF_8));
        String tooBig = java.util.Base64.getEncoder().encodeToString(
                java.util.stream.IntStream.range(0, 300_000).mapToObj(i -> "x").collect(java.util.stream.Collectors.joining())
                        .getBytes(StandardCharsets.UTF_8));
        for (String bad : new String[]{"\"%%%not-base64%%%\"", "\"" + notPng + "\"", "\"\"", "123", "\"" + tooBig + "\""}) {
            PeyCharge charge = qrCharge(",\"qrImage\":" + bad);
            assertNotNull(charge.qrImagePng(), bad.substring(0, Math.min(20, bad.length())));
            assertEquals("AB12CD34EF", charge.chargeId());
        }
    }

    @Test void theImageNeverReachesTheLogs() {
        qrCharge(",\"qrImage\":\"" + PNG_B64 + "\"");

        assertTrue(logs.list.stream().noneMatch(e -> e.getFormattedMessage().contains(PNG_B64)));
    }

    @Test void amountsAreSentAsExactPesos() {
        status = 201;
        responseBody = "{\"id\":\"X\",\"qrString\":\"q\"}";
        PeyClient client = client(Duration.ofSeconds(2));
        client.createCharge(qr(15000));
        client.createCharge(qr(1));
        client.createCharge(qr(10050));
        client.createCharge(qr(99_999_999));
        assertEquals(List.of("150", "0.01", "100.5", "999999.99"), seen.stream().map(s -> amountText(s.body())).toList());
        // sin notación científica ni ceros sobrantes
        seen.forEach(s -> assertFalse(s.body().contains("E")));
    }

    @Test void qrWithoutBankAccountOmitsTheField() throws Exception {
        status = 201;
        responseBody = "{\"id\":\"X\",\"qrString\":\"q\"}";
        client(Duration.ofSeconds(2)).createCharge(
                new PeyChargeRequest(UUID.randomUUID(), 100, PeyChargeMode.QR, null, "c", 360, null));
        assertFalse(JSON.readTree(seen.get(0).body()).has("bankAccountId"));
    }

    // ---------- emisión PUSH ----------

    @Test void pushSuccessUsesPnEndpointAndTransactionIdAsChargeId() throws Exception {
        status = 200;
        responseBody = "{\"transactionId\":\"01J5KXYZ1234567890ABCD\",\"codiId\":\"12345678901234567890\"}";
        UUID intent = UUID.randomUUID();
        PeyChargeResult result = client(Duration.ofSeconds(2)).createCharge(
                new PeyChargeRequest(intent, 10050, PeyChargeMode.PUSH, "01ACC", "Pago", 360, "5512345678"));

        PeyCharge charge = assertInstanceOf(PeyChargeResult.Accepted.class, result).charge();
        assertEquals("01J5KXYZ1234567890ABCD", charge.chargeId());
        assertNull(charge.qrPayload());
        assertEquals(NOW.plusSeconds(360), charge.expiresAt());
        Seen call = seen.get(0);
        assertEquals("/codi/pn", call.rawPath());
        assertEquals("Bearer " + SECRET, call.authorization());
        JsonNode body = JSON.readTree(call.body());
        assertEquals("5512345678", body.get("phoneNumber").asText());
        assertEquals(new java.math.BigDecimal("100.5"), body.get("amount").decimalValue());
        assertEquals(360, body.get("expiration").asInt());
        assertEquals(intent.toString(), body.get("metadata").get("intentId").asText());
        assertFalse(body.has("numRef"));
    }

    // ---------- errores de emisión ----------

    @Test void undocumentedClientErrorsAreUnknownWithoutRetry() {
        for (int code : new int[]{400, 429}) {
            seen.clear();
            status = code;
            responseBody = "{}";
            assertInstanceOf(PeyChargeResult.Unknown.class, client(Duration.ofSeconds(2)).createCharge(qr(100)), "HTTP " + code);
            assertEquals(1, seen.size(), "HTTP " + code + " no se reintenta");
        }
    }

    @Test void authenticationErrorsAreRejectedWithoutRetry() {
        assertRejected(401, "PEY_UNAUTHORIZED");
        assertRejected(403, "PEY_UNAUTHORIZED");
    }

    @Test void serverErrorsAndAmbiguousResponsesAreUnknownAndNeverRetried() {
        for (int code : new int[]{500, 503, 502, 404, 409}) {
            seen.clear();
            status = code;
            responseBody = "{\"error\":{\"type\":\"INTERNAL_SERVER_ERROR\"}}";
            assertInstanceOf(PeyChargeResult.Unknown.class, client(Duration.ofSeconds(2)).createCharge(qr(100)), "HTTP " + code);
            assertEquals(1, seen.size(), "HTTP " + code + " no se reintenta");
        }
    }

    @Test void successWithoutIdOrWithInvalidBodyIsUnknown() {
        status = 201;
        for (String bad : new String[]{"{}", "{\"qrString\":\"q\"}", "{\"id\":\"\",\"qrString\":\"q\"}", "not-json", ""}) {
            seen.clear();
            responseBody = bad;
            assertInstanceOf(PeyChargeResult.Unknown.class, client(Duration.ofSeconds(2)).createCharge(qr(100)), bad);
            assertEquals(1, seen.size());
        }
        // QR sin qrString: sin payload no se puede mostrar el cobro
        responseBody = "{\"id\":\"X\"}";
        assertInstanceOf(PeyChargeResult.Unknown.class, client(Duration.ofSeconds(2)).createCharge(qr(100)));
        // PUSH sin transactionId
        responseBody = "{\"codiId\":\"1\"}";
        status = 200;
        assertInstanceOf(PeyChargeResult.Unknown.class, client(Duration.ofSeconds(2)).createCharge(
                new PeyChargeRequest(UUID.randomUUID(), 100, PeyChargeMode.PUSH, null, "c", 360, "5512345678")));
    }

    @Test void timeoutIsUnknownWithExactlyOneRequest() {
        status = 201;
        responseBody = "{\"id\":\"X\",\"qrString\":\"q\"}";
        delayMs = 600;
        assertInstanceOf(PeyChargeResult.Unknown.class, client(Duration.ofMillis(150)).createCharge(qr(100)));
        assertEquals(1, seen.size());
    }

    @Test void connectionRefusedIsUnknown() {
        server.stop(0);
        assertInstanceOf(PeyChargeResult.Unknown.class, client(Duration.ofSeconds(1)).createCharge(qr(100)));
    }

    // ---------- diagnostico: una respuesta ambigua nunca debe ser muda ----------

    @Test void aClientErrorLogsStatusAndPeyErrorBodyButNeverTheApiKey() {
        status = 400;
        responseBody = "{\"error\":{\"type\":\"BAD_REQUEST\",\"message\":\"expiration out of range\"}}";
        assertInstanceOf(PeyChargeResult.Unknown.class, client(Duration.ofSeconds(2)).createCharge(qr(100)));
        String text = warnings();
        assertTrue(text.contains("400"), text);
        assertTrue(text.contains("expiration out of range"), text);
        assertFalse(text.contains(SECRET), text);
    }

    @Test void aSuccessWithoutUsableFieldsLogsOnlyTheFieldNamesNeverTheValues() {
        status = 201;
        responseBody = "{\"id\":\"CHARGE-SENSITIVE-123\",\"codiQr\":\"QR-PAYLOAD-SENSITIVE\"}";
        assertInstanceOf(PeyChargeResult.Unknown.class, client(Duration.ofSeconds(2)).createCharge(qr(100)));
        String text = warnings();
        assertTrue(text.contains("201"), text);
        assertTrue(text.contains("codiQr") && text.contains("id"), "nombres de campos: " + text);
        assertFalse(text.contains("CHARGE-SENSITIVE-123") || text.contains("QR-PAYLOAD-SENSITIVE"), text);
    }

    @Test void aTransportFailureLogsTheExceptionTypeAndNoBodyOrKey() {
        server.stop(0);
        assertInstanceOf(PeyChargeResult.Unknown.class, client(Duration.ofSeconds(1)).createCharge(qr(100)));
        String text = warnings();
        assertTrue(text.contains("Exception"), text);
        assertFalse(text.contains(SECRET), text);
    }

    @Test void evidenceCapturesRedacted429And5xxWithoutChangingResults() {
        UUID clinicId = UUID.randomUUID();
        status = 429;
        responseBody = "{\"message\":\"phone 5512345678 correo a@b.com\",\"apiKey\":\"" + SECRET + "\",\"qrString\":\"qr-vivo\"}";
        assertInstanceOf(PeyChargeResult.Unknown.class, evidencedClient(Duration.ofSeconds(2), clinicId, evidence::add)
                .createCharge(qr(100)));
        status = 503;
        responseBody = "{\"error\":\"server busy\"}";
        assertInstanceOf(PeyChargeResult.Unknown.class, evidencedClient(Duration.ofSeconds(2), clinicId, evidence::add)
                .createCharge(qr(100)));
        assertEquals(List.of("PEY_RATE_LIMITED", "PEY_SERVER_ERROR"), evidence.stream().map(PeyCallEvidence::causeCode).toList());
        assertEquals(List.of(429, 503), evidence.stream().map(PeyCallEvidence::httpStatus).toList());
        String all = evidence.toString() + warnings();
        assertFalse(all.contains("5512345678"));
        assertFalse(all.contains("a@b.com"));
        assertFalse(all.contains(SECRET));
        assertFalse(all.contains("qr-vivo"));
        assertTrue(evidence.stream().allMatch(e -> e.clinicId().equals(clinicId)));
    }

    @Test void unreadable2xxEvidenceContainsOnlyFieldNamesAndTimeoutGetsTimeoutCause() {
        status = 201;
        responseBody = "{\"codiQr\":\"CHARGE-SENSITIVE-123\",\"qrString\":\"QR-PAYLOAD-SENSITIVE\"}";
        assertInstanceOf(PeyChargeResult.Unknown.class, evidencedClient(Duration.ofSeconds(2), UUID.randomUUID(), evidence::add)
                .createCharge(qr(100)));
        PeyCallEvidence unreadable = evidence.getLast();
        assertEquals("PEY_UNREADABLE_2XX", unreadable.causeCode());
        assertTrue(unreadable.responseFields().contains("codiQr"));
        assertFalse(unreadable.responseFields().contains("CHARGE-SENSITIVE-123"));
        assertFalse(unreadable.responseFields().contains("QR-PAYLOAD-SENSITIVE"));
        evidence.clear();
        status = 201;
        delayMs = 600;
        assertInstanceOf(PeyChargeResult.Unknown.class, evidencedClient(Duration.ofMillis(120), UUID.randomUUID(), evidence::add)
                .createCharge(qr(100)));
        assertEquals("PEY_TIMEOUT", evidence.getFirst().causeCode());
        assertNull(evidence.getFirst().httpStatus());
    }

    @Test void evidencePortFailureNeverChangesThePeyResult() {
        status = 201;
        responseBody = "{\"id\":\"AB12CD34\",\"qrString\":\"payload\"}";
        PeyChargeResult result = evidencedClient(Duration.ofSeconds(2), UUID.randomUUID(), ignored -> {
            throw new IllegalStateException("store unavailable");
        }).createCharge(qr(100));
        assertInstanceOf(PeyChargeResult.Accepted.class, result);
    }

    private String warnings() {
        return logs.list.stream().filter(e -> e.getLevel().isGreaterOrEqual(Level.WARN))
                .map(ILoggingEvent::getFormattedMessage).collect(java.util.stream.Collectors.joining(" | "));
    }

    // ---------- consulta ----------

    @Test void qrLookupReturnsOnlyPaidTransactionsWithExactAmountAndPaidAt() {
        status = 200;
        responseBody = """
                {"items":[
                 {"id":"T3","status":"PENDING","amount":150,"dateCreated":1704067200},
                 {"id":"T2","status":"PAID","amount":100.5,"currency":"MXN","dateCreated":1704067200,"datePaid":1704067260,
                  "metadata":{"externalMetadata":{"intentId":"11111111-1111-1111-1111-111111111111"}}},
                 {"id":"T1","status":"PAID","amount":0.01,"dateCreated":1704067200,"datePaid":1704067300}],
                 "nextToken":null}""";
        PeyChargeLookupResult result = client(Duration.ofSeconds(2)).getCharge("AB12CD34EF", PeyChargeMode.QR);

        PeyChargeLookupResult.Found found = assertInstanceOf(PeyChargeLookupResult.Found.class, result);
        assertEquals(List.of(new PeyPayment("T2", 10050, Instant.ofEpochSecond(1704067260)),
                new PeyPayment("T1", 1, Instant.ofEpochSecond(1704067300))), found.payments());
        assertEquals("AB12CD34EF", found.charge().chargeId());
        assertEquals("11111111-1111-1111-1111-111111111111", found.charge().reference());
        assertEquals("GET", seen.get(0).method());
        assertEquals("/transaction/codi/qr/AB12CD34EF", seen.get(0).rawPath());
        assertEquals("Bearer " + SECRET, seen.get(0).authorization());
    }

    @Test void qrLookupWithNoTransactionsIsFoundWithEmptyPaymentsAndChargeIdAsReference() {
        status = 200;
        responseBody = "{\"items\":[],\"nextToken\":null}";
        PeyChargeLookupResult.Found found = assertInstanceOf(PeyChargeLookupResult.Found.class,
                client(Duration.ofSeconds(2)).getCharge("AB12", PeyChargeMode.QR));
        assertTrue(found.payments().isEmpty());
        assertEquals("AB12", found.charge().reference());
        assertEquals("AB12", found.charge().chargeId());
    }

    @Test void qrLookupFollowsNextTokenAcrossPages() {
        pages.put("", "{\"items\":[{\"id\":\"A\",\"status\":\"PAID\",\"amount\":1,\"datePaid\":1704067200}],\"nextToken\":\"tok/+=1\"}");
        pages.put("tok/+=1", "{\"items\":[{\"id\":\"B\",\"status\":\"PAID\",\"amount\":2,\"datePaid\":1704067201}],\"nextToken\":null}");
        PeyChargeLookupResult.Found found = assertInstanceOf(PeyChargeLookupResult.Found.class,
                evidencedClient(Duration.ofSeconds(2), UUID.randomUUID(), evidence::add).getCharge("Q", PeyChargeMode.QR));
        assertEquals(List.of("A", "B"), found.payments().stream().map(PeyPayment::transactionId).toList());
        assertEquals(2, seen.size());
        assertEquals(2, evidence.size(), "una fila por cada GET de la paginación");
        assertTrue(evidence.stream().allMatch(e -> e.operation() == PeyCallEvidence.Operation.LOOKUP_QR
                && e.outcome() == PeyCallEvidence.Outcome.FOUND && e.httpStatus() == 200));
        assertTrue(seen.get(1).query().contains("nextToken=tok%2F%2B%3D1"), seen.get(1).query());
    }

    @Test void qrLookupWithTooManyPagesIsInconclusive() {
        pages.put("", "{\"items\":[],\"nextToken\":\"n\"}");
        pages.put("n", "{\"items\":[],\"nextToken\":\"n\"}");
        assertInstanceOf(PeyChargeLookupResult.Inconclusive.class,
                client(Duration.ofSeconds(2)).getCharge("Q", PeyChargeMode.QR));
        assertEquals(PeyApi.MAX_LOOKUP_PAGES, seen.size());
    }

    @Test void pushLookupPaidTransactionIsReturnedAsPayment() {
        status = 200;
        responseBody = "{\"id\":\"01TX\",\"status\":\"PAID\",\"amount\":102.5,\"datePaid\":1704067260,"
                + "\"metadata\":{\"externalMetadata\":{\"intentId\":\"22222222-2222-2222-2222-222222222222\"}}}";
        PeyChargeLookupResult.Found found = assertInstanceOf(PeyChargeLookupResult.Found.class,
                client(Duration.ofSeconds(2)).getCharge("01TX", PeyChargeMode.PUSH));
        assertEquals(List.of(new PeyPayment("01TX", 10250, Instant.ofEpochSecond(1704067260))), found.payments());
        assertEquals("22222222-2222-2222-2222-222222222222", found.charge().reference());
        assertEquals("01TX", found.charge().chargeId());
        assertEquals("/transaction/01TX", seen.get(0).rawPath());
    }

    @Test void pushLookupPendingHasNoPayments() {
        status = 200;
        responseBody = "{\"id\":\"01TX\",\"status\":\"PENDING\",\"amount\":10}";
        PeyChargeLookupResult.Found found = assertInstanceOf(PeyChargeLookupResult.Found.class,
                client(Duration.ofSeconds(2)).getCharge("01TX", PeyChargeMode.PUSH));
        assertTrue(found.payments().isEmpty());
        assertEquals(1000L, found.charge().amountCents());
    }

    @Test void lookup404IsConclusiveAndOtherFailuresAreInconclusive() {
        status = 404;
        assertInstanceOf(PeyChargeLookupResult.ConclusiveNotFound.class,
                client(Duration.ofSeconds(2)).getCharge("nope", PeyChargeMode.QR));
        assertInstanceOf(PeyChargeLookupResult.ConclusiveNotFound.class,
                client(Duration.ofSeconds(2)).getCharge("nope", PeyChargeMode.PUSH));
        for (int code : new int[]{500, 503, 429, 401, 400}) {
            status = code;
            assertInstanceOf(PeyChargeLookupResult.Inconclusive.class,
                    client(Duration.ofSeconds(2)).getCharge("x", PeyChargeMode.QR), "HTTP " + code);
        }
    }

    @Test void lookupWithUnreadableBodyOrTimeoutIsInconclusive() {
        status = 200;
        for (String bad : new String[]{"not-json", "{}", "{\"items\":\"x\"}",
                "{\"items\":[{\"id\":\"T\",\"status\":\"PAID\",\"amount\":1}]}",           // PAID sin datePaid
                "{\"items\":[{\"id\":\"T\",\"status\":\"PAID\",\"amount\":1.005,\"datePaid\":1}]}", // fracción de centavo
                "{\"items\":[{\"status\":\"PAID\",\"amount\":1,\"datePaid\":1}]}"}) {        // sin id
            responseBody = bad;
            assertInstanceOf(PeyChargeLookupResult.Inconclusive.class,
                    client(Duration.ofSeconds(2)).getCharge("x", PeyChargeMode.QR), bad);
        }
        responseBody = "{\"items\":[]}";
        delayMs = 600;
        assertInstanceOf(PeyChargeLookupResult.Inconclusive.class,
                client(Duration.ofMillis(150)).getCharge("x", PeyChargeMode.QR));
    }

    @Test void lookupEncodesChargeIdInPath() {
        status = 404;
        client(Duration.ofSeconds(2)).getCharge("a/b c?d", PeyChargeMode.PUSH);
        assertEquals("/transaction/a%2Fb%20c%3Fd", seen.get(0).rawPath());
    }

    @Test void blankChargeIdIsInconclusiveWithoutCallingPey() {
        assertInstanceOf(PeyChargeLookupResult.Inconclusive.class, client(Duration.ofSeconds(2)).getCharge(" ", PeyChargeMode.QR));
        assertTrue(seen.isEmpty());
    }

    // ---------- secreto y configuración ----------

    @Test void apiKeyNeverAppearsInLogsToStringOrResults() {
        PeyClient client = client(Duration.ofSeconds(2));
        status = 500;
        PeyChargeResult unknown = client.createCharge(qr(100));
        status = 400;
        PeyChargeResult rejected = client.createCharge(qr(100));
        PeyChargeLookupResult lookup = client.getCharge("x", PeyChargeMode.QR);
        assertFalse(client.toString().contains(SECRET));
        assertFalse(unknown.toString().contains(SECRET));
        assertFalse(rejected.toString().contains(SECRET));
        assertFalse(lookup.toString().contains(SECRET));
        assertTrue(logs.list.stream().noneMatch(e -> e.getFormattedMessage().contains(SECRET)));
    }

    @Test void constructorErrorsDoNotLeakApiKey() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> new HttpPeyClient(
                URI.create("http://api.pey.mx"), PeyApiKey.of(SECRET), JSON, Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofMillis(500), Duration.ofSeconds(2), Duration.ofSeconds(2)));
        assertFalse(String.valueOf(e.getMessage()).contains(SECRET));
        assertThrows(IllegalArgumentException.class, () -> new HttpPeyClient(
                URI.create("https://user:pw@api.pey.mx"), PeyApiKey.of(SECRET), JSON, Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofMillis(500), Duration.ofSeconds(2), Duration.ofSeconds(2)));
        assertThrows(IllegalArgumentException.class, () -> new HttpPeyClient(
                URI.create(base), PeyApiKey.of(SECRET), JSON, Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ZERO, Duration.ofSeconds(2), Duration.ofSeconds(2)));
    }

    @Test void apiConstantsMatchPeyDocumentation() {
        assertEquals("/codi/qr", PeyApi.CREATE_QR_PATH);
        assertEquals("/codi/pn", PeyApi.CREATE_PUSH_PATH);
        assertEquals("/transaction/", PeyApi.TRANSACTION_PATH);
        assertEquals("/transaction/codi/qr/", PeyApi.QR_TRANSACTIONS_PATH);
        assertEquals("Authorization", PeyApi.AUTHORIZATION_HEADER);
        assertEquals("Bearer ", PeyApi.AUTHORIZATION_PREFIX);
        assertEquals(360, PeyApi.MIN_EXPIRATION_SECONDS);
        assertEquals(40, PeyApi.MAX_CONCEPT_LENGTH);
    }

    // ---------- soporte ----------

    private void assertRejected(int code, String reason) {
        seen.clear();
        status = code;
        responseBody = "{\"error\":{\"message\":\"x\",\"type\":\"T\"}}";
        PeyChargeResult.Rejected rejected = assertInstanceOf(PeyChargeResult.Rejected.class,
                client(Duration.ofSeconds(2)).createCharge(qr(100)));
        assertEquals(reason, rejected.reasonCode());
        assertEquals(1, seen.size());
    }

    private static String amountText(String body) {
        try { return JSON.readTree(body).get("amount").decimalValue().toPlainString(); }
        catch (IOException e) { throw new IllegalStateException(e); }
    }

    private static PeyChargeRequest qr(long cents) {
        return new PeyChargeRequest(UUID.randomUUID(), cents, PeyChargeMode.QR, "01ACC", "Consulta", 600, null);
    }

    private HttpPeyClient client(Duration total) {
        return new HttpPeyClient(URI.create(base), PeyApiKey.of(SECRET), JSON, Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofMillis(500), Duration.ofSeconds(2), total);
    }

    private HttpPeyClient evidencedClient(Duration total, UUID clinic, PeyCallEvidencePort port) {
        return new HttpPeyClient(clinic, URI.create(base), PeyApiKey.of(SECRET), JSON, Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofMillis(500), Duration.ofSeconds(2), total, port);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String query = exchange.getRequestURI().getRawQuery();
        seen.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().getRawPath(), query == null ? "" : query,
                exchange.getRequestHeaders().getFirst("Authorization"),
                String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type")), body));
        if (delayMs > 0) {
            try { Thread.sleep(delayMs); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        String out = responseBody;
        if (!pages.isEmpty()) {
            String token = "";
            if (query != null && query.startsWith("nextToken=")) {
                token = java.net.URLDecoder.decode(query.substring("nextToken=".length()), StandardCharsets.UTF_8);
            }
            out = pages.getOrDefault(token, "{}");
        }
        byte[] bytes = out.getBytes(StandardCharsets.UTF_8);
        try {
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) exchange.getResponseBody().write(bytes);
        } catch (IOException ignored) {
            // el cliente ya abandonó por timeout
        } finally {
            exchange.close();
        }
    }
}
