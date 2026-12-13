package com.jclinical.payments.infra.adapters.in.messaging;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.jclinical.payments.domain.issuance.CodiIssuanceService;
import com.jclinical.payments.domain.issuance.IssuanceCommand;
import com.jclinical.payments.domain.issuance.IssuanceKind;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * B6: el listener de {@code appointment.request.resolved} solo traduce y delega. Un mensaje antiguo, un outcome distinto
 * de {@code PAYMENT_REQUIRED} o un {@code PAYMENT_REQUIRED} incompleto jamas crean un intent (A1).
 */
class RequestResolvedListenerTest {

    private static final UUID EVENT = UUID.fromString("a0000000-0000-0000-0000-000000000001");
    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID REQUEST = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final UUID HOLD = UUID.fromString("60000000-0000-0000-0000-000000000001");
    private static final UUID DOCTOR = UUID.fromString("70000000-0000-0000-0000-000000000001");
    private static final Instant VALID_UNTIL = Instant.parse("2026-12-14T16:30:00Z");

    private final CodiIssuanceService service = mock(CodiIssuanceService.class);
    private final RequestResolvedListener listener = new RequestResolvedListener(service);

    private static RequestResolvedMessage message(String outcome, UUID hold, UUID doctor, Long deposit, Instant validUntil) {
        return new RequestResolvedMessage(EVENT, CLINIC, REQUEST, outcome, hold, doctor, deposit, validUntil);
    }

    @Test
    void aCompletePaymentRequiredBecomesTheFirstAttemptCommand() {
        listener.onRequestResolved(message("PAYMENT_REQUIRED", HOLD, DOCTOR, 15_000L, VALID_UNTIL));

        ArgumentCaptor<IssuanceCommand> captor = ArgumentCaptor.forClass(IssuanceCommand.class);
        verify(service).handle(captor.capture());
        IssuanceCommand command = captor.getValue();
        assertEquals(IssuanceKind.REQUEST_RESOLVED, command.kind());
        assertEquals(EVENT, command.commandId());
        assertEquals(CLINIC, command.clinicId());
        assertEquals(REQUEST, command.requestId());
        assertEquals(HOLD, command.holdId());
        assertEquals(DOCTOR, command.doctorStaffId());
        assertEquals(15_000L, command.depositCents());
        assertEquals(VALID_UNTIL, command.validUntil());
        assertEquals(1, command.attemptNumber());
    }

    @Test
    void otherOutcomesAreIgnored() {
        for (String outcome : new String[]{"BOOKED", "REJECTED", "OPTIONS_PROPOSED", "EXPIRED", null}) {
            listener.onRequestResolved(message(outcome, HOLD, DOCTOR, 15_000L, VALID_UNTIL));
        }

        verify(service, never()).handle(any());
    }

    @Test
    void anIncompletePaymentRequiredNeverCreatesAnIntentByDefault() {
        listener.onRequestResolved(message("PAYMENT_REQUIRED", null, DOCTOR, 15_000L, VALID_UNTIL));
        listener.onRequestResolved(message("PAYMENT_REQUIRED", HOLD, null, 15_000L, VALID_UNTIL));
        listener.onRequestResolved(message("PAYMENT_REQUIRED", HOLD, DOCTOR, null, VALID_UNTIL));
        listener.onRequestResolved(message("PAYMENT_REQUIRED", HOLD, DOCTOR, 0L, VALID_UNTIL));
        listener.onRequestResolved(message("PAYMENT_REQUIRED", HOLD, DOCTOR, 15_000L, null));
        listener.onRequestResolved(null);

        verify(service, never()).handle(any());
    }

    @Test
    void parsesTheJsonThatAutomationPublishesIgnoringTheFieldsPaymentsDoesNotUse() throws Exception {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        String json = """
                {"eventId":"a0000000-0000-0000-0000-000000000001","clinicId":"20000000-0000-0000-0000-000000000001",
                 "requestId":"30000000-0000-0000-0000-000000000001","conversationId":"90000000-0000-0000-0000-000000000001",
                 "outcome":"PAYMENT_REQUIRED","doctorName":"Dra. Demo","start":"2026-12-20T10:00:00",
                 "end":"2026-12-20T10:30:00","reason":null,"options":[],"occurredAt":"2026-12-14T10:00:00",
                 "holdId":"60000000-0000-0000-0000-000000000001","doctorStaffId":"70000000-0000-0000-0000-000000000001",
                 "depositCents":15000,"validUntil":"2026-12-14T16:30:00Z"}
                """;

        RequestResolvedMessage parsed = mapper.readValue(json, RequestResolvedMessage.class);

        assertEquals(new RequestResolvedMessage(EVENT, CLINIC, REQUEST, "PAYMENT_REQUIRED", HOLD, DOCTOR, 15_000L,
                VALID_UNTIL), parsed);
    }

    @Test
    void anOldMessageWithoutThePaymentFieldsParsesToNullsAndIsIgnored() throws Exception {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        String json = """
                {"eventId":"a0000000-0000-0000-0000-000000000001","clinicId":"20000000-0000-0000-0000-000000000001",
                 "requestId":"30000000-0000-0000-0000-000000000001","outcome":"BOOKED"}
                """;

        listener.onRequestResolved(mapper.readValue(json, RequestResolvedMessage.class));

        verify(service, never()).handle(any());
    }
}
