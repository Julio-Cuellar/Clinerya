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
    /** Tope del cuerpo de error de Pey que se registra: es texto de diagnostico, nunca el QR ni la clave. */
    private static final int MAX_LOGGED_BODY = 300;
    private final URI baseUri;
    private final PeyApiKey apiKey;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final HttpClient http;
    private final Duration readTimeout;
    private final Duration totalTimeout;

    /**
     * Construye el adaptador con timeouts independientes de conexión, lectura y operación total.
     *
     * @param baseUri URL base de Pey (HTTPS; HTTP solo en loopback para pruebas), sin credenciales
     * @param clock reloj de Payments con el que se calcula {@code expiresAt = ahora + expirationSeconds}
     */
    public HttpPeyClient(URI baseUri, PeyApiKey apiKey, ObjectMapper mapper, Clock clock,
                         Duration connectTimeout, Duration readTimeout, Duration totalTimeout) {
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
                    // Pey respondio 2xx: el cobro pudo existir aunque no podamos leerlo. Solo nombres de campo, jamas valores.
                    LOG.warn("Pey respondio HTTP {} al emitir pero sin id/qrString legibles; campos recibidos={}",
                            code, fieldNames(response.body()));
                    return new PeyChargeResult.Unknown();
                }
                return new PeyChargeResult.Accepted(charge);
            }
            LOG.warn("Pey respondio HTTP {} al emitir; cuerpo={}", code, safeBody(response.body()));
            // Solo autenticación prueba que Pey no creó nada; 400/429 carecen de garantía documentada.
            return switch (code) {
                case 401, 403 -> new PeyChargeResult.Rejected("PEY_UNAUTHORIZED");
                default -> new PeyChargeResult.Unknown();
            };
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("La emision en Pey fue interrumpida antes de recibir respuesta");
            return new PeyChargeResult.Unknown();
        } catch (Exception e) {
            // Timeout, IO o cuerpo ilegible: el cobro pudo haberse creado; no se reintenta. Solo el tipo de la falla.
            LOG.warn("La emision en Pey fallo sin respuesta utilizable: {}", e.getClass().getSimpleName());
            return new PeyChargeResult.Unknown();
        }
    }

    @Override
    public PeyChargeLookupResult getCharge(String chargeId, PeyChargeMode mode) {
        Objects.requireNonNull(mode, "mode");
        if (chargeId == null || chargeId.isBlank()) return new PeyChargeLookupResult.Inconclusive();
        try {
            String encoded = encode(chargeId);
            return mode == PeyChargeMode.QR ? lookupQr(chargeId, encoded) : lookupTransaction(chargeId, encoded);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new PeyChargeLookupResult.Inconclusive();
        } catch (Exception e) {
            return new PeyChargeLookupResult.Inconclusive();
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

    /** Cuerpo de error recortado y en una linea; Pey no devuelve secretos en sus errores. */
    private static String safeBody(String body) {
        if (body == null || body.isBlank()) return "<vacio>";
        String oneLine = body.replaceAll("\\s+", " ").strip();
        return oneLine.length() <= MAX_LOGGED_BODY ? oneLine : oneLine.substring(0, MAX_LOGGED_BODY) + "...";
    }

    /** Nombres de los campos de primer nivel de una respuesta 2xx (nunca sus valores). */
    private String fieldNames(String body) {
        try {
            JsonNode json = mapper.readTree(body);
            if (json == null || !json.isObject()) return "<no es un objeto JSON>";
            List<String> names = new ArrayList<>();
            json.fieldNames().forEachRemaining(names::add);
            return names.toString();
        } catch (Exception e) {
            return "<cuerpo ilegible>";
        }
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
        CompletableFuture<HttpResponse<String>> future =
                http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        try {
            return future.get(totalTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            future.cancel(true);
            throw e;
        }
    }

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
