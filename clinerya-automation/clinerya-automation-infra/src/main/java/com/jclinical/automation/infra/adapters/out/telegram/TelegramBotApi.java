package com.jclinical.automation.infra.adapters.out.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.automation.domain.telegram.TelegramBotPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.Map;

/** Cliente Bot API. Las excepciones del cliente se sustituyen porque la URL contiene el token. */
public class TelegramBotApi implements TelegramBotPort {
    private final RestClient client;
    private final ObjectMapper json;
    private final String baseUrl;
    public TelegramBotApi(RestClient client, ObjectMapper json, String baseUrl) {
        this.client = client; this.json = json; this.baseUrl = baseUrl.replaceAll("/+$", "");
    }
    @Override public String getBotUsername(String token) {
        JsonNode result = call(token, "getMe", Map.of());
        String username = result.path("username").asText("");
        if (username.isBlank()) throw safeFailure(true);
        return username;
    }
    @Override public void setWebhook(String token, String url, String secret) {
        if (!call(token, "setWebhook", Map.of("url", url, "secret_token", secret)).asBoolean(false)) throw safeFailure(true);
    }
    @Override public void deleteWebhook(String token) {
        if (!call(token, "deleteWebhook", Map.of()).asBoolean(false)) throw safeFailure(true);
    }
    @Override public boolean webhookIsActive(String token, String expectedUrl) {
        return expectedUrl.equals(call(token, "getWebhookInfo", Map.of()).path("url").asText());
    }
    public JsonNode sendMessage(String token, Map<String, Object> body) { return call(token, "sendMessage", body); }
    public JsonNode answerCallbackQuery(String token, Map<String, Object> body) { return call(token, "answerCallbackQuery", body); }
    public JsonNode sendPhoto(String token, long chatId, byte[] png, String caption) {
        try {
            MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
            form.add("chat_id", Long.toString(chatId));
            if (caption != null && !caption.isBlank()) form.add("caption", caption.length() > 1024 ? caption.substring(0, 1024) : caption);
            HttpHeaders fileHeaders = new HttpHeaders(); fileHeaders.setContentType(MediaType.IMAGE_PNG);
            form.add("photo", new HttpEntity<>(new ByteArrayResource(png) {
                @Override public String getFilename() { return "payment-qr.png"; }
            }, fileHeaders));
            String response = client.post().uri(methodUrl(token, "sendPhoto")).contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(form).retrieve().body(String.class);
            return requireOk(response);
        } catch (SafeTelegramException e) { throw e; }
        catch (RestClientResponseException e) { throw safeFailure(isRejectedStatus(e)); }
        catch (RuntimeException e) { throw safeFailure(false); }
    }
    private JsonNode call(String token, String method, Map<String, ?> body) {
        try {
            String response = client.post().uri(methodUrl(token, method)).contentType(MediaType.APPLICATION_JSON)
                    .body(body).retrieve().body(String.class);
            return requireOk(response);
        } catch (SafeTelegramException e) { throw e; }
        catch (RestClientResponseException e) { throw safeFailure(isRejectedStatus(e)); }
        catch (RuntimeException e) { throw safeFailure(false); }
    }
    private JsonNode requireOk(String response) {
        try {
            JsonNode root = json.readTree(response == null ? "{}" : response);
            if (!root.path("ok").asBoolean(false)) throw safeFailure(true);
            return root.path("result");
        } catch (SafeTelegramException e) { throw e; }
        catch (Exception e) { throw safeFailure(false); }
    }
    private String methodUrl(String token, String method) { return baseUrl + "/bot" + token + "/" + method; }
    private static boolean isRejectedStatus(RestClientResponseException e) {
        return e.getStatusCode().value() == 401 || e.getStatusCode().value() == 404;
    }
    private static SafeTelegramException safeFailure(boolean rejected) { return new SafeTelegramException(rejected); }
    public static final class SafeTelegramException extends TelegramBotPort.TelegramBotException {
        public SafeTelegramException(boolean rejected) { super(rejected); }
    }
}
