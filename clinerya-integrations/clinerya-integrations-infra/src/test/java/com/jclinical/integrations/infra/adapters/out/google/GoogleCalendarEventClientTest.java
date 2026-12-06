package com.jclinical.integrations.infra.adapters.out.google;

import com.jclinical.integrations.domain.model.CalendarCredentials;
import com.jclinical.integrations.domain.model.CalendarEventDraft;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GoogleCalendarEventClientTest {
    private static final String API = "https://www.googleapis.com/calendar/v3/calendars";
    private final CalendarCredentials credentials = CalendarCredentials.builder()
            .googleCalendarId("calendar@example.com").accessToken("access-token")
            .googleAccountEmail("doctor@example.com").build();

    @Test
    void createsUpdatesAndDeletesEventsWithBearerAuthentication() {
        StubExchange exchange = new StubExchange(
                response(HttpStatus.OK, "{\"id\":\"google-event-1\"}"),
                response(HttpStatus.OK, "{}"),
                response(HttpStatus.NO_CONTENT, ""));
        GoogleCalendarEventClient client = client(exchange);
        CalendarEventDraft draft = new CalendarEventDraft("Consulta", "Notas",
                LocalDateTime.of(2026, 4, 5, 9, 0), LocalDateTime.of(2026, 4, 5, 10, 0), UUID.randomUUID());

        assertEquals("google-event-1", client.createEvent(credentials, draft));
        client.updateEvent(credentials, "google-event-1", draft);
        client.deleteEvent(credentials, "google-event-1");

        assertEquals(3, exchange.requests.size());
        assertEquals("POST", exchange.requests.get(0).method().name());
        assertEquals(API + "/calendar@example.com/events", exchange.requests.get(0).url().toString());
        assertEquals("Bearer access-token", exchange.requests.get(0).headers().getFirst("Authorization"));
        assertEquals("PATCH", exchange.requests.get(1).method().name());
        assertTrue(exchange.requests.get(1).url().toString().endsWith("/events/google-event-1"));
        assertEquals("DELETE", exchange.requests.get(2).method().name());
    }

    @Test
    void listsPagesParsesTimedAndAllDayEventsAndCarriesSyncToken() {
        StubExchange exchange = new StubExchange(
                response(HttpStatus.OK, """
                        {"nextPageToken":"page-2","items":[
                          {"id":"timed","status":"confirmed","summary":"Visita","description":"Control",
                           "start":{"dateTime":"2026-04-05T09:00:00-06:00"},
                           "end":{"dateTime":"2026-04-05T10:00:00-06:00"},
                           "extendedProperties":{"private":{"jclinicalAppointmentId":"a1"}}},
                          {"id":"all-day","status":"cancelled","start":{"date":"2026-04-06"},
                           "end":{"date":"2026-04-07"}},
                          {"id":"malformed","start":{"dateTime":"not-a-date"},"end":{"date":"2026-04-07"}}
                        ]}
                        """),
                response(HttpStatus.OK, "{\"items\":[],\"nextSyncToken\":\"sync-next\"}"));
        GoogleCalendarEventClient client = client(exchange);

        var page = client.listEvents(credentials, "sync-old");

        assertEquals(2, page.events().size());
        assertEquals("sync-next", page.nextSyncToken());
        assertFalse(page.tokenInvalid());
        var timed = page.events().get(0);
        assertEquals("timed", timed.googleEventId());
        assertEquals("Visita", timed.summary());
        assertEquals("Control", timed.description());
        assertEquals(LocalDateTime.of(2026, 4, 5, 9, 0), timed.start());
        assertEquals(LocalDateTime.of(2026, 4, 5, 10, 0), timed.end());
        assertFalse(timed.cancelled());
        assertTrue(timed.createdByJClinical());
        var allDay = page.events().get(1);
        assertEquals(LocalDateTime.of(2026, 4, 6, 0, 0), allDay.start());
        assertEquals(LocalDateTime.of(2026, 4, 6, 23, 59, 59), allDay.end());
        assertTrue(allDay.cancelled());
        assertFalse(allDay.createdByJClinical());
        assertTrue(exchange.requests.get(0).url().getQuery().contains("syncToken=sync-old"));
        assertTrue(exchange.requests.get(1).url().getQuery().contains("pageToken=page-2"));
    }

    @Test
    void handlesInitialIncrementalAndExpiredSyncModes() {
        StubExchange initial = new StubExchange(response(HttpStatus.OK, "{\"items\":[]}"));
        client(initial).listEvents(credentials, "  ");
        assertTrue(initial.requests.get(0).url().getQuery().contains("timeMin="));

        CalendarCredentials importHistory = CalendarCredentials.builder().googleCalendarId("primary")
                .accessToken("token").importPastEvents(true).build();
        StubExchange history = new StubExchange(response(HttpStatus.OK, "{\"items\":[]}"));
        client(history).listEvents(importHistory, null);
        assertNull(history.requests.get(0).url().getQuery());

        StubExchange expired = new StubExchange(response(HttpStatus.GONE, "{}"));
        var reset = client(expired).listEvents(credentials, "stale");
        assertTrue(reset.tokenInvalid());
        assertTrue(reset.events().isEmpty());
        assertNull(reset.nextSyncToken());
    }

    @Test
    void treatsMissingDeleteAsSuccessAndPropagatesOtherHttpFailures() {
        GoogleCalendarEventClient missing = client(new StubExchange(response(HttpStatus.NOT_FOUND, "{}")));
        missing.deleteEvent(credentials, "gone");

        GoogleCalendarEventClient failure = client(new StubExchange(response(HttpStatus.BAD_GATEWAY, "{}")));
        assertThrows(RuntimeException.class, () -> failure.deleteEvent(credentials, "event"));
    }

    private static GoogleCalendarEventClient client(StubExchange exchange) {
        return new GoogleCalendarEventClient("America/Mexico_City", exchange.client());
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
