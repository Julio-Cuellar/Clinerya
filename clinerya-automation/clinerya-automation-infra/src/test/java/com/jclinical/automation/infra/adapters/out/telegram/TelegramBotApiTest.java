package com.jclinical.automation.infra.adapters.out.telegram;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class TelegramBotApiTest {
    private HttpServer server;
    private TelegramBotApi api;
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();
    private final AtomicReference<String> response = new AtomicReference<>("{\"ok\":true,\"result\":{\"username\":\"test_bot\"}}");

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = response.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.start();
        api = new TelegramBotApi(RestClient.builder().build(), new ObjectMapper(), "http://localhost:" + server.getAddress().getPort());
    }
    @AfterEach void stop() { server.stop(0); }

    @Test void getMeAndSetWebhookUseBotApiJsonContract() {
        assertEquals("test_bot", api.getBotUsername("123456:TEST-token"));
        assertTrue(path.get().endsWith("/getMe"));
        response.set("{\"ok\":true,\"result\":true}");
        api.setWebhook("123456:TEST-token", "https://clinic.example/hook", "A_Secret-123");
        assertTrue(path.get().endsWith("/setWebhook"));
        assertTrue(body.get().contains("\"secret_token\":\"A_Secret-123\""));
        assertTrue(body.get().contains("https://clinic.example/hook"));
    }

    @Test void apiFailuresNeverExposeTheTokenOrProviderBody() {
        response.set("{\"ok\":false,\"description\":\"bad token\"}");
        RuntimeException error = assertThrows(RuntimeException.class, () -> api.getBotUsername("123456:TEST-never-log"));
        assertFalse(error.getMessage().contains("123456:TEST-never-log"));
        assertFalse(error.getMessage().contains("bad token"));
    }

    @Test void sendMessageUsesJsonAndSendPhotoUsesMultipart() {
        api.sendMessage("123456:TEST-token", Map.of("chat_id", 77, "text", "Hola", "reply_markup",
                Map.of("inline_keyboard", new Object[]{new Object[]{Map.of("text", "Elegir", "callback_data", "op_1")}})));
        assertTrue(path.get().endsWith("/sendMessage"));
        assertTrue(body.get().contains("\"callback_data\":\"op_1\""));
        api.sendPhoto("123456:TEST-token", 77, new byte[]{1, 2, 3}, "QR");
        assertTrue(path.get().endsWith("/sendPhoto"));
        assertTrue(body.get().contains("name=\"photo\""));
        assertTrue(body.get().contains("name=\"caption\""));
    }
}
