package com.jclinical.integrations.infra.adapters.out.google;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GoogleOAuthClientTest {
    private static final String REDIRECT = "https://app.example/callback?from=calendar";

    @Test
    void buildsAuthorizationUrlWithEncodedStateAndOfflineConsent() {
        var client = client(new StubExchange());

        String url = client.buildAuthorizationUrl("clinic / 42&state");

        assertTrue(url.startsWith("https://accounts.google.com/o/oauth2/v2/auth?"));
        assertTrue(url.contains("client_id=client-id"));
        assertTrue(url.contains("redirect_uri="));
        assertTrue(url.contains("app.example"));
        assertTrue(url.contains("access_type=offline"));
        assertTrue(url.contains("prompt=consent"));
        assertTrue(url.contains("state="));
        assertTrue(url.contains("%26state"));
    }

    @Test
    void exchangesAndRefreshesTokensAndComputesExpiry() {
        StubExchange exchange = new StubExchange(
                response(HttpStatus.OK, "{\"access_token\":\"access-1\",\"refresh_token\":\"refresh-1\",\"expires_in\":1200}"),
                response(HttpStatus.OK, "{\"access_token\":\"access-2\",\"expires_in\":600}"));
        var client = client(exchange);

        var exchanged = client.exchangeAuthorizationCode("code + value");
        var refreshed = client.refreshAccessToken("refresh / token");

        assertEquals("access-1", exchanged.accessToken());
        assertEquals("refresh-1", exchanged.refreshToken());
        assertNotNull(exchanged.expiry());
        assertEquals("access-2", refreshed.accessToken());
        assertEquals(2, exchange.requests.size());
        assertEquals("POST", exchange.requests.get(0).method().name());
        assertTrue(exchange.requests.get(0).url().toString().endsWith("/token"));
        assertEquals("application/x-www-form-urlencoded", exchange.requests.get(0).headers().getContentType().toString());
    }

    @Test
    void fetchesAccountEmailAndReturnsNullForEmptyBody() {
        StubExchange exchange = new StubExchange(
                response(HttpStatus.OK, "{\"email\":\"doctor@example.com\"}"),
                response(HttpStatus.OK, "null"));
        var client = client(exchange);

        assertEquals("doctor@example.com", client.fetchAccountEmail("bearer-token"));
        assertEquals("Bearer bearer-token", exchange.requests.get(0).headers().getFirst("Authorization"));
        assertEquals(null, client.fetchAccountEmail("bearer-token"));
    }

    @Test
    void validatesConfigurationRejectsEmptyTokenResponseAndIgnoresRevokeFailures() {
        assertThrows(IllegalStateException.class, () -> new GoogleOAuthClient(" ", "secret", REDIRECT));
        assertThrows(IllegalStateException.class, () -> new GoogleOAuthClient("client", null, REDIRECT));

        var empty = client(new StubExchange(response(HttpStatus.OK, "null")));
        assertThrows(IllegalStateException.class, () -> empty.exchangeAuthorizationCode("code"));

        StubExchange revoke = new StubExchange(response(HttpStatus.BAD_GATEWAY, "{}"));
        client(revoke).revokeToken("token with space");
        assertTrue(revoke.requests.get(0).url().toString().contains("token=token+with+space"));
    }

    private static GoogleOAuthClient client(StubExchange exchange) {
        return new GoogleOAuthClient("client-id", "client-secret", REDIRECT, exchange.client());
    }

    private static StubExchange.Response response(HttpStatus status, String body) {
        return new StubExchange.Response(status, body);
    }

    private static final class StubExchange {
        private final Queue<Response> responses = new ArrayDeque<>();
        private final List<ClientRequest> requests = new ArrayList<>();

        private StubExchange(Response... responses) {
            this.responses.addAll(List.of(responses));
        }

        private WebClient client() {
            ExchangeFunction exchange = request -> {
                requests.add(request);
                Response response = this.responses.remove();
                return Mono.just(org.springframework.web.reactive.function.client.ClientResponse
                        .create(response.status()).header("Content-Type", "application/json")
                        .body(response.body()).build());
            };
            return WebClient.builder().exchangeFunction(exchange).build();
        }

        private record Response(HttpStatus status, String body) {}
    }
}
