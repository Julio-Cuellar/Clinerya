package com.jclinical.payments.infra.adapters.out.pey;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jclinical.payments.domain.codi.PeyCodiQrPort;
import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import com.jclinical.payments.domain.secret.PeyApiKey;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Server-side Pey API adapter for CoDi QR create and payment lookup operations. */
public final class PeyCodiQrClient implements PeyCodiQrPort {

    private static final int MAX_TRANSACTION_PAGES = 100;

    private final RestClient restClient;
    private final ClinicPeyCredentialsPort clinicCredentials;
    private final ObjectMapper objectMapper;

    public PeyCodiQrClient(RestClient restClient, ClinicPeyCredentialsPort clinicCredentials, ObjectMapper objectMapper) {
        this.restClient = Objects.requireNonNull(restClient, "El cliente HTTP de Pey es obligatorio.");
        this.clinicCredentials = Objects.requireNonNull(clinicCredentials, "Las credenciales Pey por clínica son obligatorias.");
        this.objectMapper = Objects.requireNonNull(objectMapper, "El serializador JSON es obligatorio.");
    }

    @Override
    public CreatedQr createFixedQr(UUID clinicId, CreateQrCommand command) {
        Objects.requireNonNull(clinicId, "La clínica de la cuenta Pey es obligatoria.");
        Objects.requireNonNull(command, "Los datos del QR CoDi son obligatorios.");
        PeyApiKey key = requireApiKey(clinicId);
        ObjectNode body = objectMapper.createObjectNode()
                .put("amount", command.amountMxn())
                .put("concept", command.concept())
                .put("expiration", command.expirationSeconds())
                .put("generateImage", true);
        if (command.metadata() != null) {
            body.set("metadata", objectMapper.valueToTree(command.metadata()));
        }

        JsonNode response = execute("POST /codi/qr", () -> restClient.post()
                .uri("/codi/qr")
                .headers(headers -> headers.setBearerAuth(key.reveal()))
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class));

        if (response == null || !response.isObject()) {
            throw malformedResponse("POST /codi/qr", "se esperaba un objeto JSON");
        }
        String id = textField(response, "id");
        String qrString = textField(response, "qrString");
        if (id == null || id.isBlank() || qrString == null || qrString.isBlank()) {
            throw malformedResponse("POST /codi/qr", "faltan id o qrString");
        }
        JsonNode imageNode = response.get("qrImage");
        String image = imageNode == null || imageNode.isNull() ? null : imageNode.isTextual() ? imageNode.textValue() : null;
        if (imageNode != null && !imageNode.isNull() && !imageNode.isTextual()) {
            throw malformedResponse("POST /codi/qr", "qrImage debe ser una cadena base64 o null");
        }
        return new CreatedQr(id, qrString, image);
    }

    @Override
    public List<PaidTransaction> findPaidTransactions(UUID clinicId, String peyQrId) {
        Objects.requireNonNull(clinicId, "La clínica de la cuenta Pey es obligatoria.");
        if (peyQrId == null || peyQrId.isBlank()) {
            throw new IllegalArgumentException("El ID del QR CoDi de Pey es obligatorio.");
        }
        PeyApiKey key = requireApiKey(clinicId);
        String nextToken = null;
        Set<String> seenTokens = new HashSet<>();
        Map<String, PaidTransaction> paidTransactions = new LinkedHashMap<>();

        for (int pageNumber = 0; pageNumber < MAX_TRANSACTION_PAGES; pageNumber++) {
            String token = nextToken;
            JsonNode response = execute("GET /transaction/codi/qr/{id}", () -> restClient.get()
                    .uri(uriBuilder -> {
                        var builder = uriBuilder.path("/transaction/codi/qr/{id}");
                        if (token != null) {
                            builder.queryParam("nextToken", token);
                        }
                        return builder.build(peyQrId);
                    })
                    .headers(headers -> headers.setBearerAuth(key.reveal()))
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(JsonNode.class));

            if (response == null || !response.isObject()) {
                throw malformedResponse("GET /transaction/codi/qr/{id}", "se esperaba un objeto JSON");
            }
            JsonNode items = response.get("items");
            if (items == null || !items.isArray()) {
                throw malformedResponse("GET /transaction/codi/qr/{id}", "items debe ser un arreglo");
            }
            for (JsonNode item : items) {
                if (!item.isObject()) {
                    throw malformedResponse("GET /transaction/codi/qr/{id}", "cada transacción debe ser un objeto");
                }
                String status = textField(item, "status");
                if ("PAID".equals(status)) {
                    String transactionId = textField(item, "id");
                    JsonNode amountNode = item.get("amount");
                    String currency = textField(item, "currency");
                    if (transactionId == null || transactionId.isBlank() || amountNode == null || !amountNode.isNumber()) {
                        throw malformedResponse("GET /transaction/codi/qr/{id}", "el pago PAID requiere id y monto numérico");
                    }
                    if (!"MXN".equals(currency)) {
                        throw malformedResponse("GET /transaction/codi/qr/{id}", "el pago PAID no indica moneda MXN");
                    }
                    PaidTransaction paid = new PaidTransaction(transactionId, amountNode.decimalValue());
                    PaidTransaction previous = paidTransactions.putIfAbsent(transactionId, paid);
                    if (previous != null && previous.amountMxn().compareTo(paid.amountMxn()) != 0) {
                        throw malformedResponse("GET /transaction/codi/qr/{id}", "Pey repitió el ID de pago con montos distintos");
                    }
                }
                if (!"PENDING".equals(status)) {
                    throw malformedResponse("GET /transaction/codi/qr/{id}", "el estado de transacción es inválido");
                }
            }

            JsonNode nextTokenNode = response.get("nextToken");
            nextToken = nextTokenNode == null || nextTokenNode.isNull() ? null : nextTokenNode.isTextual() ? nextTokenNode.textValue() : null;
            if (nextTokenNode != null && !nextTokenNode.isNull() && (!nextTokenNode.isTextual() || nextToken.isBlank())) {
                throw malformedResponse("GET /transaction/codi/qr/{id}", "nextToken debe ser una cadena no vacía o null");
            }
            if (nextToken == null) {
                return List.copyOf(paidTransactions.values());
            }
            if (!seenTokens.add(nextToken)) {
                throw malformedResponse("GET /transaction/codi/qr/{id}", "Pey repitió el token de paginación");
            }
        }
        throw new IllegalStateException("Pey CoDi devolvió más de " + MAX_TRANSACTION_PAGES + " páginas sin terminar la consulta.");
    }

    private PeyApiKey requireApiKey(UUID clinicId) {
        return clinicCredentials.findByClinic(clinicId).map(credentials -> credentials.apiKey()).orElseThrow(() -> new IllegalStateException(
                "La clínica no tiene una API key de Pey configurada; se bloqueó la llamada."));
    }

    private static String textField(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.textValue() : null;
    }

    private static IllegalStateException malformedResponse(String operation, String reason) {
        return new IllegalStateException("La respuesta de Pey para " + operation + " es inválida: " + reason + ".");
    }

    private static <T> T execute(String operation, Request<T> request) {
        try {
            return request.run();
        } catch (RestClientResponseException rejected) {
            throw new IllegalStateException("Pey rechazó " + operation + " con HTTP " + rejected.getStatusCode().value() + ".", rejected);
        } catch (RestClientException unavailable) {
            throw new IllegalStateException("No se pudo completar " + operation + " con Pey.", unavailable);
        }
    }

    @FunctionalInterface
    private interface Request<T> {
        T run();
    }
}
