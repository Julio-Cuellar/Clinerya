package com.jclinical.integrations.infra.config;

import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.integrations.domain.model.CalendarCredentials;
import com.jclinical.integrations.infra.adapters.out.persistence.StaffCalendarCredentialsEntity;
import com.jclinical.integrations.infra.adapters.out.persistence.StaffCalendarCredentialsMapper;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntegrationsConfigurationTest {

    private final IntegrationsRabbitConfig rabbit = new IntegrationsRabbitConfig();

    @Test
    void declaresDurableAppointmentQueuesWithDeadLetterRoutes() {
        List<Queue> queues = List.of(rabbit.appointmentScheduledQueue(), rabbit.appointmentRescheduledQueue(),
                rabbit.appointmentCancelledQueue(), rabbit.appointmentDeletedQueue());
        List<String> names = List.of(IntegrationsRabbitConfig.APPOINTMENT_SCHEDULED_QUEUE,
                IntegrationsRabbitConfig.APPOINTMENT_RESCHEDULED_QUEUE,
                IntegrationsRabbitConfig.APPOINTMENT_CANCELLED_QUEUE,
                IntegrationsRabbitConfig.APPOINTMENT_DELETED_QUEUE);
        List<String> routes = List.of(DomainEventRoutingKeys.APPOINTMENT_SCHEDULED,
                DomainEventRoutingKeys.APPOINTMENT_RESCHEDULED,
                DomainEventRoutingKeys.APPOINTMENT_CANCELLED,
                DomainEventRoutingKeys.APPOINTMENT_DELETED);

        for (int index = 0; index < queues.size(); index++) {
            Queue queue = queues.get(index);
            assertEquals(names.get(index), queue.getName());
            assertTrue(queue.isDurable());
            assertEquals(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE,
                    queue.getArguments().get("x-dead-letter-exchange"));
            assertEquals(routes.get(index), queue.getArguments().get("x-dead-letter-routing-key"));
        }
        assertEquals(IntegrationsRabbitConfig.DEAD_LETTER_QUEUE, rabbit.integrationsDeadLetterQueue().getName());
        assertTrue(rabbit.integrationsDeadLetterQueue().isDurable());
    }

    @Test
    void bindsAppointmentAndDeadLetterQueuesToTheirRoutingKeys() {
        Queue scheduled = rabbit.appointmentScheduledQueue();
        Queue rescheduled = rabbit.appointmentRescheduledQueue();
        Queue cancelled = rabbit.appointmentCancelledQueue();
        Queue deleted = rabbit.appointmentDeletedQueue();
        Queue deadLetters = rabbit.integrationsDeadLetterQueue();
        TopicExchange events = new TopicExchange("domain.events");
        DirectExchange deadLetterExchange = new DirectExchange(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE);
        List<Binding> bindings = List.of(
                rabbit.appointmentScheduledBinding(scheduled, events),
                rabbit.appointmentRescheduledBinding(rescheduled, events),
                rabbit.appointmentCancelledBinding(cancelled, events),
                rabbit.appointmentDeletedBinding(deleted, events),
                rabbit.integrationsDeadLetterScheduledBinding(deadLetters, deadLetterExchange),
                rabbit.integrationsDeadLetterRescheduledBinding(deadLetters, deadLetterExchange),
                rabbit.integrationsDeadLetterCancelledBinding(deadLetters, deadLetterExchange),
                rabbit.integrationsDeadLetterDeletedBinding(deadLetters, deadLetterExchange));

        assertEquals(List.of(DomainEventRoutingKeys.APPOINTMENT_SCHEDULED,
                        DomainEventRoutingKeys.APPOINTMENT_RESCHEDULED,
                        DomainEventRoutingKeys.APPOINTMENT_CANCELLED,
                        DomainEventRoutingKeys.APPOINTMENT_DELETED,
                        DomainEventRoutingKeys.APPOINTMENT_SCHEDULED,
                        DomainEventRoutingKeys.APPOINTMENT_RESCHEDULED,
                        DomainEventRoutingKeys.APPOINTMENT_CANCELLED,
                        DomainEventRoutingKeys.APPOINTMENT_DELETED),
                bindings.stream().map(Binding::getRoutingKey).toList());
    }

    @Test
    void fallbackCredentialsMapperRoundTripsEveryFieldAndHandlesNull() {
        StaffCalendarCredentialsMapper mapper = new IntegrationsDomainConfig().staffCalendarCredentialsMapper();
        LocalDateTime created = LocalDateTime.of(2026, 1, 2, 3, 4);
        CalendarCredentials credentials = CalendarCredentials.builder().id(UUID.randomUUID()).clinicId(UUID.randomUUID())
                .staffId(UUID.randomUUID()).googleAccountEmail("staff@example.com").accessToken("access")
                .refreshToken("refresh").tokenExpiry(created.plusHours(1)).googleCalendarId("calendar")
                .calendarSyncToken("sync").importPastEvents(true).createdAt(created).updatedAt(created.plusMinutes(1)).build();

        StaffCalendarCredentialsEntity entity = mapper.toEntity(credentials);
        CalendarCredentials roundTrip = mapper.toDomain(entity);

        assertEquals(credentials.getId(), entity.getId());
        assertEquals(credentials.getClinicId(), entity.getClinicId());
        assertEquals(credentials.getStaffId(), entity.getStaffId());
        assertEquals(credentials.getGoogleAccountEmail(), entity.getGoogleAccountEmail());
        assertEquals(credentials.getAccessToken(), entity.getAccessToken());
        assertEquals(credentials.getRefreshToken(), entity.getRefreshToken());
        assertEquals(credentials.getTokenExpiry(), entity.getTokenExpiry());
        assertEquals(credentials.getGoogleCalendarId(), entity.getGoogleCalendarId());
        assertEquals(credentials.getCalendarSyncToken(), entity.getCalendarSyncToken());
        assertTrue(entity.isImportPastEvents());
        assertEquals(credentials.getCreatedAt(), entity.getCreatedAt());
        assertEquals(credentials.getUpdatedAt(), roundTrip.getUpdatedAt());
        assertEquals(credentials.getRefreshToken(), roundTrip.getRefreshToken());
        assertTrue(roundTrip.isImportPastEvents());
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));
        assertFalse(CalendarCredentials.builder().importPastEvents(false).build().isImportPastEvents());
    }
}
