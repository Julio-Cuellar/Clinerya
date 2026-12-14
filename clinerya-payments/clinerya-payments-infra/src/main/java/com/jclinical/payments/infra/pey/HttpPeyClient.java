package com.jclinical.payments.infra.pey;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jclinical.payments.domain.pey.*;
import com.jclinical.payments.domain.secret.PeyApiKey;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.UUID;

/**
 * Adaptador HTTP del contrato real de Pey (ver {@link PeyApi}). Cada emisión es UNA sola petición:
 * Pey no ofrece idempotencia, así que un timeout/5xx/respuesta ambigua es {@code Unknown} y jamás se
 * reintenta. Nunca registra cuerpos, la API key ni excepciones externas.
 *
 * <p>Los montos se convierten con {@link BigDecimal} en el borde: centavos {@code long} internos,
 * pesos decimales en Pey; no se usa {@code double}.
 */
public final class HttpPeyClient implements PeyClient {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(HttpPeyClient.class);
    private final URI baseUri;
    private final UUID clinicId;
    private final PeyCallEvidencePort evidence;
    private final PeyApiKey apiKey;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final HttpClient http;
    private final Duration readTimeout;
    private final Duration totalTimeout;
    private final ThreadLocal<Integer> lastHttpStatus = new ThreadLocal<>();
    private final ThreadLocal<List<CallResponse>> lookupResponses = new ThreadLocal<>();

    /**
     * Construye el adaptador con timeouts independientes de conexión, lectura y operación total.
     *
     * @param baseUri URL base de Pey (HTTPS; HTTP solo en loopback para pruebas), sin credenciales
     * @param clock reloj de Payments con el que se calcula {@code expiresAt = ahora + expirationSeconds}
     */
    public HttpPeyClient(URI baseUri, PeyApiKey apiKey, ObjectMapper mapper, Clock clock,
                         Duration connectTimeout, Duration readTimeout, Duration totalTimeout) {
        this(null, baseUri, apiKey, mapper, clock, connectTimeout, readTimeout, totalTimeout, PeyCallEvidencePort.NOOP);
    }

    /** Constructor con clínica y puerto de evidencia durable. */
    public HttpPeyClient(UUID clinicId, URI baseUri, PeyApiKey apiKey, ObjectMapper mapper, Clock clock,
                         Duration connectTimeout, Duration readTimeout, Duration totalTimeout,
                         PeyCallEvidencePort evidence) {
        this.clinicId = clinicId;
        this.evidence = Objects.requireNonNull(evidence);
        this.baseUri = validateBaseUri(baseUri);
        this.apiKey = Objects.requireNonNull(apiKey);
        // Copia con decimales exactos: los montos de Pey llegan como número JSON y no deben pasar por double.
        this.mapper = Objects.requireNonNull(mapper).copy().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        this.clock = Objects.requireNonNull(clock);
        this.readTimeout = positive(readTimeout, "readTimeout");
        this.totalTimeout = positive(totalTimeout, "totalTimeout");
        this.http = HttpClient.newBuilder().connectTimeout(positive(connectTimeout, "connectTimeout")).build();
    }

    @Override
    public PeyChargeResult createCharge(PeyChargeRequest request) {
        Instant started = clock.instant();
        long startNanos = System.nanoTime();
        PeyCallEvidence.Operation operation = request.mode() == PeyChargeMode.QR
                ? PeyCallEvidence.Operation.CREATE_QR : PeyCallEvidence.Operation.CREATE_PUSH;
        try {
            boolean qr = request.mode() == PeyChargeMode.QR;
            ObjectNode body = mapper.createObjectNode();
            body.put("amount", pesos(request.amountCents()));
            if (!qr) body.put("phoneNumber", request.phoneNumber());
            if (request.bankAccountId() != null) body.put("bankAccountId", request.bankAccountId());
            if (qr) body.put("generateImage", false);
            body.put("concept", request.concept());
            body.put("expiration", request.expirationSeconds());
            body.putObject("metadata").put(PeyApi.METADATA_INTENT_ID, request.intentId().toString());
            HttpRequest httpRequest = authorized(HttpRequest.newBuilder(uri(qr ? PeyApi.CREATE_QR_PATH : PeyApi.CREATE_PUSH_PATH))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))).build();
            HttpResponse<String> response = send(httpRequest);
            int code = response.statusCode();
            if (code >= 200 && code < 300) {
                PeyCharge charge = parseEmission(response.body(), request, qr);
                if (charge == null) {
                    String fields = redactedFieldNames(response.body());
                    LOG.warn("Pey respondio HTTP {} al emitir pero sin id/qrString legibles; campos recibidos={}", code, fields);
                    recordEvidence(request.intentId(), operation, started, startNanos, code, PeyCallEvidence.Outcome.UNKNOWN,
                            "PEY_UNREADABLE_2XX", null, fields, null, null);
                    return new PeyChargeResult.Unknown();
                }
                recordEvidence(request.intentId(), operation, started, startNanos, code, PeyCallEvidence.Outcome.ACCEPTED,
                        null, null, null, null, last4(charge.chargeId()));
                return new PeyChargeResult.Accepted(charge);
            }
            String excerpt = PeyErrorRedactor.redact(response.body(), apiKey.reveal());
            LOG.warn("Pey respondio HTTP {} al emitir; cuerpo={}", code, excerpt);
            // Solo autenticación prueba que Pey no creó nada; 400/429 carecen de garantía documentada.
            boolean rejected = code == 401 || code == 403;
            String cause = causeForStatus(code);
            recordEvidence(request.intentId(), operation, started, startNanos, code,
                    rejected ? PeyCallEvidence.Outcome.REJECTED : PeyCallEvidence.Outcome.UNKNOWN,
                    cause, excerpt, null, null, null);
            return rejected ? new PeyChargeResult.Rejected("PEY_UNAUTHORIZED") : new PeyChargeResult.Unknown();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("La emision en Pey fue interrumpida antes de recibir respuesta: {}", safeExceptionType(e));
            recordEvidence(request.intentId(), operation, started, startNanos, null, PeyCallEvidence.Outcome.UNKNOWN,
                    "PEY_INTERRUPTED", null, null, safeExceptionType(e), null);
            return new PeyChargeResult.Unknown();
        } catch (Exception e) {
            // Timeout, IO o cuerpo ilegible: el cobro pudo haberse creado; no se reintenta. Solo el tipo de la falla.
            String cause = exceptionCause(e);
            LOG.warn("La emision en Pey fallo sin respuesta utilizable: {}", safeExceptionType(e));
            recordEvidence(request.intentId(), operation, started, startNanos, null, PeyCallEvidence.Outcome.UNKNOWN,
                    cause, null, null, safeExceptionType(e), null);
            return new PeyChargeResult.Unknown();
        }
    }

    @Override
    public PeyChargeLookupResult getCharge(String chargeId, PeyChargeMode mode) {
        Objects.requireNonNull(mode, "mode");
        if (chargeId == null || chargeId.isBlank()) return new PeyChargeLookupResult.Inconclusive();
        PeyCallEvidence.Operation operation = mode == PeyChargeMode.QR
                ? PeyCallEvidence.Operation.LOOKUP_QR : PeyCallEvidence.Operation.LOOKUP_TX;
        lastHttpStatus.remove();
        List<CallResponse> responses = new ArrayList<>();
        lookupResponses.set(responses);
        try {
            String encoded = encode(chargeId);
            PeyChargeLookupResult result = mode == PeyChargeMode.QR ? lookupQr(chargeId, encoded) : lookupTransaction(chargeId, encoded);
            PeyCallEvidence.Outcome outcome = result instanceof PeyChargeLookupResult.Found ? PeyCallEvidence.Outcome.FOUND
                    : result instanceof PeyChargeLookupResult.ConclusiveNotFound ? PeyCallEvidence.Outcome.NOT_FOUND
                    : PeyCallEvidence.Outcome.INCONCLUSIVE;
            recordLookupResponses(operation, responses, outcome, null, chargeId);
            return result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            recordLookupResponses(operation, responses, PeyCallEvidence.Outcome.INCONCLUSIVE, e, chargeId);
            return new PeyChargeLookupResult.Inconclusive();
        } catch (Exception e) {
            recordLookupResponses(operation, responses, PeyCallEvidence.Outcome.INCONCLUSIVE, e, chargeId);
            return new PeyChargeLookupResult.Inconclusive();
        } finally {
            lookupResponses.remove();
        }
    }

    /** QR: lee hasta {@link PeyApi#MAX_LOOKUP_PAGES} páginas; si aún quedan, la lista está incompleta. */
    private PeyChargeLookupResult lookupQr(String chargeId, String encodedId) throws Exception {
        List<JsonNode> items = new ArrayList<>();
        String token = null;
        for (int page = 0; page < PeyApi.MAX_LOOKUP_PAGES; page++) {
            String path = PeyApi.QR_TRANSACTIONS_PATH + encodedId + (token == null ? "" : "?nextToken=" + encode(token));
            HttpResponse<String> response = send(authorized(HttpRequest.newBuilder(uri(path)).GET()).build());
            PeyChargeLookupResult early = lookupStatus(response.statusCode());
            if (early != null) return early;
            JsonNode json = mapper.readTree(response.body());
            if (json == null || !json.path("items").isArray()) return new PeyChargeLookupResult.Inconclusive();
            json.get("items").forEach(items::add);
            String next = text(json, "nextToken");
            if (next == null || next.isBlank()) return found(chargeId, items);
            token = next;
        }
        return new PeyChargeLookupResult.Inconclusive();
    }

    /** Push: una sola transacción; es pago solo si está PAID. */
    private PeyChargeLookupResult lookupTransaction(String chargeId, String encodedId) throws Exception {
        HttpResponse<String> response = send(authorized(HttpRequest.newBuilder(uri(PeyApi.TRANSACTION_PATH + encodedId)).GET()).build());
        PeyChargeLookupResult early = lookupStatus(response.statusCode());
        if (early != null) return early;
        JsonNode json = mapper.readTree(response.body());
        if (json == null || !json.isObject()) return new PeyChargeLookupResult.Inconclusive();
        return found(chargeId, List.of(json));
    }

    /** null = 2xx, hay que leer el cuerpo; 404 es la única ausencia concluyente. */
    private static PeyChargeLookupResult lookupStatus(int code) {
        if (code >= 200 && code < 300) return null;
        return code == 404 ? new PeyChargeLookupResult.ConclusiveNotFound() : new PeyChargeLookupResult.Inconclusive();
    }

    /**
     * Reconstruye el cobro con lo que Pey devuelve: {@code reference} es el {@code intentId} de
     * {@code metadata.externalMetadata} si viene en alguna transacción; si no, el chargeId (no existe
     * referencia comercial consultable y {@link PeyCharge} no admite referencia vacía). El monto del cobro
     * es el de la primera transacción (0 si un QR aún no tiene ninguna) y no hay {@code expiresAt}.
     */
    private PeyChargeLookupResult found(String chargeId, List<JsonNode> items) {
        try {
            List<PeyPayment> payments = new ArrayList<>();
            String reference = null;
            long chargeCents = -1;
            for (JsonNode item : items) {
                long cents = cents(item.get("amount"));
                if (chargeCents < 0) chargeCents = cents;
                if (reference == null) reference = intentIdOf(item);
                if (!PeyApi.STATUS_PAID.equals(text(item, "status"))) continue;
                String id = text(item, "id");
                JsonNode paid = item.get("datePaid");
                if (id == null || id.isBlank() || paid == null || !paid.canConvertToLong() || !paid.isIntegralNumber())
                    return new PeyChargeLookupResult.Inconclusive();
                payments.add(new PeyPayment(id, cents, Instant.ofEpochSecond(paid.longValue())));
            }
            String ref = reference == null || reference.isBlank() ? chargeId : reference;
            PeyCharge charge = new PeyCharge(ref, chargeId, Math.max(chargeCents, 0), null, null);
            return new PeyChargeLookupResult.Found(charge, payments);
        } catch (RuntimeException e) {
            return new PeyChargeLookupResult.Inconclusive();
        }
    }

    private static String intentIdOf(JsonNode transaction) {
        JsonNode value = transaction.path("metadata").path("externalMetadata").path(PeyApi.METADATA_INTENT_ID);
        return value.isTextual() ? value.asText() : null;
    }

    /** QR: id + qrString obligatorios. Push: transactionId (el {@code codiId} no se conserva: el contrato no lo usa). */

    /** Nombres de los campos de primer nivel de una respuesta 2xx (nunca sus valores). */
    private String redactedFieldNames(String body) {
        try {
            JsonNode json = mapper.readTree(body);
            if (json == null || !json.isObject()) return "<no es un objeto JSON>";
            List<String> names = new ArrayList<>();
            json.fieldNames().forEachRemaining(names::add);
            return PeyErrorRedactor.redact(names.toString(), apiKey.reveal());
        } catch (Exception e) {
            return "<cuerpo ilegible>";
        }
    }

    private void recordEvidence(UUID intentId, PeyCallEvidence.Operation operation, Instant started, long startNanos,
                                Integer status, PeyCallEvidence.Outcome outcome, String cause, String excerpt,
                                String fields, String exceptionType, String chargeRefLast4) {
        String safeExcerpt = PeyErrorRedactor.redact(excerpt, apiKey.reveal());
        String safeFields = fields == null ? null : PeyErrorRedactor.redact(fields, apiKey.reveal());
        String safeType = exceptionType == null ? null : PeyErrorRedactor.redact(exceptionType, apiKey.reveal());
        try {
            evidence.record(new PeyCallEvidence(UUID.randomUUID(), clinicId, intentId, operation, started,
                    Math.max(0, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)), status, outcome,
                    cause, safeExcerpt, safeFields, safeType, chargeRefLast4));
        } catch (RuntimeException e) {
            LOG.warn("No se pudo guardar evidencia de Pey: {}", e.getClass().getSimpleName());
        }
    }

    private static String last4(String value) {
        return value == null ? null : value.substring(Math.max(0, value.length() - 4));
    }

    private static String causeForStatus(int code) {
        if (code == 400) return "PEY_BAD_REQUEST";
        if (code == 429) return "PEY_RATE_LIMITED";
        if (code == 401 || code == 403) return "PEY_UNAUTHORIZED";
        if (code >= 500) return "PEY_SERVER_ERROR";
        return "PEY_OTHER_STATUS";
    }

    private static String exceptionCause(Exception e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.net.http.HttpTimeoutException || cause instanceof java.util.concurrent.TimeoutException)
                return "PEY_TIMEOUT";
        }
        return "PEY_IO_ERROR";
    }

    private String safeExceptionType(Exception e) {
        return PeyErrorRedactor.redact(e.getClass().getSimpleName(), apiKey.reveal());
    }

    private PeyCharge parseEmission(String body, PeyChargeRequest request, boolean qr) {
        try {
            JsonNode json = mapper.readTree(body);
            if (json == null) return null;
            String chargeId = text(json, qr ? "id" : "transactionId");
            String qrString = qr ? text(json, "qrString") : null;
            if (chargeId == null || chargeId.isBlank() || (qr && (qrString == null || qrString.isBlank()))) return null;
            return new PeyCharge(request.intentId().toString(), chargeId, request.amountCents(),
                    clock.instant().plusSeconds(request.expirationSeconds()), qrString,
                    qr ? imageOrRender(json.get("qrImage"), qrString) : null);
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] imageOrRender(JsonNode image, String qrString) {
        byte[] provided = qrImage(image);
        return provided == null ? PeyQrPng.render(qrString) : provided;
    }

    /** Tope de la imagen decodificada: un QR CoDi pesa pocos KB; más que esto no es un QR de Pey. */
    static final int MAX_QR_IMAGE_BYTES = 256 * 1024;
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

    /**
     * {@code qrImage}: PNG en base64. La imagen es un extra: si falta o no es un PNG razonable se descarta sin
     * invalidar el cobro que Pey ya creó (la falla aquí no debe convertirse en UNKNOWN ni en una reemisión).
     */
    private static byte[] qrImage(JsonNode node) {
        if (node == null || !node.isTextual() || node.asText().isBlank()) return null;
        try {
            byte[] png = java.util.Base64.getDecoder().decode(node.asText());
            if (png.length < PNG_SIGNATURE.length || png.length > MAX_QR_IMAGE_BYTES) return null;
            for (int i = 0; i < PNG_SIGNATURE.length; i++) {
                if (png[i] != PNG_SIGNATURE[i]) return null;
            }
            return png;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Centavos {@code long} -> pesos exactos sin ceros sobrantes ni notación científica (15000 -> 150, 1 -> 0.01). */
    private static BigDecimal pesos(long cents) {
        BigDecimal pesos = BigDecimal.valueOf(cents, 2).stripTrailingZeros();
        return pesos.scale() < 0 ? pesos.setScale(0) : pesos;
    }

    /** Pesos (número JSON) -> centavos exactos; una fracción de centavo, un no-número o un monto <= 0 lanzan. */
    private static long cents(JsonNode amount) {
        if (amount == null || !amount.isNumber()) throw new IllegalArgumentException("amount ilegible");
        long cents = amount.decimalValue().setScale(2, RoundingMode.UNNECESSARY).movePointRight(2).longValueExact();
        if (cents < 0) throw new IllegalArgumentException("amount negativo");
        return cents;
    }

    private HttpRequest.Builder authorized(HttpRequest.Builder builder) {
        // PeyApiKey se revela únicamente en el header de salida; nunca se agrega a mensajes de error.
        return builder.header(PeyApi.AUTHORIZATION_HEADER, PeyApi.AUTHORIZATION_PREFIX + apiKey.reveal())
                .timeout(readTimeout);
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        Instant requestStarted = clock.instant();
        long requestStartNanos = System.nanoTime();
        CompletableFuture<HttpResponse<String>> future =
                http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        try {
            HttpResponse<String> response = future.get(totalTimeout.toMillis(), TimeUnit.MILLISECONDS);
            lastHttpStatus.set(response.statusCode());
            List<CallResponse> calls = lookupResponses.get();
            if (calls != null) calls.add(new CallResponse(requestStarted, requestStartNanos, response.statusCode(), response.body(), null));
            return response;
        } catch (Exception e) {
            future.cancel(true);
            List<CallResponse> calls = lookupResponses.get();
            if (calls != null) calls.add(new CallResponse(requestStarted, requestStartNanos, null, null, e.getClass().getSimpleName()));
            throw e;
        }
    }

    private void recordLookupResponses(PeyCallEvidence.Operation operation, List<CallResponse> calls,
                                      PeyCallEvidence.Outcome outcome, Exception failure, String chargeId) {
        if (calls.isEmpty()) {
            Instant now = clock.instant();
            recordEvidence(null, operation, now, System.nanoTime(), null, outcome,
                    failure == null ? "PEY_OTHER_STATUS" : exceptionCause(failure), null, null,
                    failure == null ? null : failure.getClass().getSimpleName(), last4(chargeId));
            return;
        }
        for (CallResponse call : calls) {
            String cause = call.status() == null
                    ? failure == null ? "PEY_IO_ERROR" : exceptionCause(failure)
                    : call.status() == 404 && outcome == PeyCallEvidence.Outcome.NOT_FOUND ? null :
                    call.status() >= 400 ? causeForStatus(call.status()) :
                    outcome == PeyCallEvidence.Outcome.INCONCLUSIVE ? "PEY_UNREADABLE_2XX" : null;
            String excerpt = call.status() != null && call.status() >= 400
                    ? PeyErrorRedactor.redact(call.body(), apiKey.reveal()) : null;
            String fields = call.status() != null && call.status() < 400 && outcome == PeyCallEvidence.Outcome.INCONCLUSIVE
                    ? redactedFieldNames(call.body()) : null;
            recordEvidence(null, operation, call.startedAt(), call.startNanos(), call.status(), outcome, cause,
                    excerpt, fields, call.exceptionType(), last4(chargeId));
        }
    }

    private record CallResponse(Instant startedAt, long startNanos, Integer status, String body, String exceptionType) { }

    private URI uri(String path) { return baseUri.resolve(path); }

    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20"); }

    static URI validateBaseUri(URI uri) {
        Objects.requireNonNull(uri, "baseUri");
        boolean secure = "https".equalsIgnoreCase(uri.getScheme());
        boolean localTest = "http".equalsIgnoreCase(uri.getScheme())
                && ("localhost".equalsIgnoreCase(uri.getHost()) || "127.0.0.1".equals(uri.getHost())
                || "[::1]".equals(uri.getHost()) || "::1".equals(uri.getHost()));
        if (!(secure || localTest)
                || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null)
            throw new IllegalArgumentException("La URL base de Pey debe ser HTTPS (HTTP solo para loopback de pruebas), sin credenciales");
        return uri;
    }

    static Duration positive(Duration duration, String name) {
        Objects.requireNonNull(duration, name);
        if (duration.isZero() || duration.isNegative()) throw new IllegalArgumentException(name + " debe ser positiva");
        return duration;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    @Override
    public String toString() { return "HttpPeyClient[baseUri=" + baseUri.getHost() + "]"; }
}
