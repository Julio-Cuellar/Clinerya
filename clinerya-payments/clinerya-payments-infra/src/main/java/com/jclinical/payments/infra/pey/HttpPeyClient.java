package com.jclinical.payments.infra.pey;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.pey.*;
import com.jclinical.payments.domain.secret.PeyApiKey;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Adaptador HTTP de Pey. No reintenta llamadas ambiguas y nunca registra cuerpo, llave ni excepciones externas. */
public final class HttpPeyClient implements PeyClient {
    private final URI baseUri;
    private final PeyApiKey apiKey;
    private final PeyApiAssumptions api;
    private final ObjectMapper mapper;
    private final HttpClient http;
    private final Duration readTimeout;
    private final Duration totalTimeout;

    /** Construye el adaptador con timeouts independientes de conexión, lectura y operación total. */
    public HttpPeyClient(URI baseUri, PeyApiKey apiKey, PeyApiAssumptions api, ObjectMapper mapper,
                         Duration connectTimeout, Duration readTimeout, Duration totalTimeout) {
        this.baseUri = validateBaseUri(baseUri);
        this.apiKey = Objects.requireNonNull(apiKey);
        this.api = Objects.requireNonNull(api);
        this.mapper = Objects.requireNonNull(mapper);
        this.readTimeout = positive(readTimeout, "readTimeout");
        this.totalTimeout = positive(totalTimeout, "totalTimeout");
        this.http = HttpClient.newBuilder().connectTimeout(positive(connectTimeout, "connectTimeout")).build();
    }

    @Override
    public PeyChargeResult createCharge(PeyChargeRequest request) {
        try {
            BigDecimal pesos = BigDecimal.valueOf(request.amountCents(), 2).setScale(2, RoundingMode.UNNECESSARY);
            String body = mapper.writeValueAsString(Map.of(api.referenceField(), request.intentId().toString(),
                    api.amountField(), pesos, api.currencyField(), api.currencyValue(),
                    api.channelField(), request.mode().name()));
            HttpRequest httpRequest = authorized(HttpRequest.newBuilder(uri(api.createPath()))
                    .header("Content-Type", "application/json")
                    .header(api.idempotencyHeader(), request.idempotencyKey())
                    .POST(HttpRequest.BodyPublishers.ofString(body))).build();
            HttpResponse<String> response = send(httpRequest);
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                PeyCharge charge = parseCharge(response.body());
                return charge == null ? new PeyChargeResult.Unknown() : new PeyChargeResult.Accepted(charge);
            }
            // El plan identifica 401/422 como rechazo definitivo; otros 4xx podrían ser ambiguos.
            if (response.statusCode() == 401 || response.statusCode() == 422)
                return new PeyChargeResult.Rejected("HTTP_" + response.statusCode());
            return new PeyChargeResult.Unknown();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new PeyChargeResult.Unknown();
        } catch (IOException | RuntimeException | TimeoutException | ExecutionException e) {
            return new PeyChargeResult.Unknown();
        }
    }

    @Override
    public PeyChargeLookupResult getCharge(String reference) {
        try {
            String encoded = URLEncoder.encode(reference, StandardCharsets.UTF_8).replace("+", "%20");
            HttpRequest request = authorized(HttpRequest.newBuilder(uri(api.lookupPathPrefix() + encoded)).GET()).build();
            HttpResponse<String> response = send(request);
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                PeyCharge charge = parseCharge(response.body());
                return charge == null ? new PeyChargeLookupResult.Inconclusive() : new PeyChargeLookupResult.Found(charge);
            }
            if (response.statusCode() == 404 && api.notFoundIsConclusive())
                return new PeyChargeLookupResult.ConclusiveNotFound();
            return new PeyChargeLookupResult.Inconclusive();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new PeyChargeLookupResult.Inconclusive();
        } catch (RuntimeException | TimeoutException | ExecutionException e) {
            return new PeyChargeLookupResult.Inconclusive();
        }
    }

    private HttpRequest.Builder authorized(HttpRequest.Builder builder) {
        // PeyApiKey se revela únicamente en el header de salida; nunca se agrega a mensajes de error.
        return builder.header(api.authorizationHeader(), api.authorizationPrefix() + apiKey.reveal())
                .timeout(readTimeout);
    }

    private HttpResponse<String> send(HttpRequest request)
            throws InterruptedException, ExecutionException, TimeoutException {
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .get(totalTimeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    private URI uri(String path) { return baseUri.resolve(path); }

    private static URI validateBaseUri(URI uri) {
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

    private static Duration positive(Duration duration, String name) {
        Objects.requireNonNull(duration, name);
        if (duration.isZero() || duration.isNegative()) throw new IllegalArgumentException(name + " debe ser positiva");
        return duration;
    }

    private PeyCharge parseCharge(String body) {
        try {
            JsonNode json = mapper.readTree(body);
            String reference = text(json, api.referenceField());
            String chargeId = text(json, api.chargeIdField());
            JsonNode amountNode = json.get(api.amountField());
            if (reference == null || chargeId == null || amountNode == null) return null;
            long cents = new BigDecimal(amountNode.asText()).setScale(2, RoundingMode.UNNECESSARY)
                    .movePointRight(2).longValueExact();
            Instant expires = null;
            String expiration = text(json, api.expiresAtField());
            if (expiration != null) expires = Instant.parse(expiration);
            return new PeyCharge(reference, chargeId, cents, expires, text(json, api.qrPayloadField()));
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }
}
