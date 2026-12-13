package com.jclinical.payments.infra.fraud;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** PRE_QR HTTP adapter; URL/token are configuration inputs, errors fail closed and are never logged. */
public final class HttpFraudAssessmentAdapter implements FraudAssessmentPort {
    private static final Duration TOTAL_TIMEOUT = Duration.ofMillis(800);
    private final URI endpoint;
    private final String serviceToken;
    private final HttpClient client;
    private final ObjectMapper mapper;

    public HttpFraudAssessmentAdapter(URI baseUri, String serviceToken, ObjectMapper objectMapper) {
        this.endpoint = baseUri.resolve("/internal/v1/assessments/pre-qr");
        this.serviceToken = serviceToken;
        this.client = HttpClient.newBuilder().connectTimeout(TOTAL_TIMEOUT).build();
        this.mapper = objectMapper.copy().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES);
    }

    @Override public PreQrResponse assessPreQr(PreQrRequest request) {
        try {
            HttpRequest httpRequest = HttpRequest.newBuilder(endpoint).timeout(TOTAL_TIMEOUT)
                    .header("Authorization", "Bearer " + serviceToken).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(request))).build();
            HttpResponse<byte[]> response = client.send(httpRequest, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() < 200 || response.statusCode() >= 300) return denied(request);
            PreQrResponse decoded = mapper.readValue(response.body(), PreQrResponse.class);
            if (!"PRE_QR".equals(decoded.stage()) || !request.requestId().equals(decoded.requestId())
                    || !request.paymentIntentId().equals(decoded.paymentIntentId())) return denied(request);
            return decoded;
        } catch (Exception ignored) {
            return denied(request);
        }
    }

    private PreQrResponse denied(PreQrRequest request) {
        return new PreQrResponse("1.0", UUID.nameUUIDFromBytes((request.requestId()+":fail-closed").getBytes()),
                request.requestId(), request.paymentIntentId(), "PRE_QR", Decision.BLOCK, 100, "v1.0.0",
                List.of(), OffsetDateTime.now(java.time.ZoneOffset.UTC));
    }
}
