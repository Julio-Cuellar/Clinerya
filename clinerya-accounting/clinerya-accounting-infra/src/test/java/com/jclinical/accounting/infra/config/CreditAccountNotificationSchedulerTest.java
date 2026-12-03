package com.jclinical.accounting.infra.config;

import com.jclinical.accounting.domain.model.CreditAccountAlert;
import com.jclinical.accounting.domain.ports.in.ManageOpeningBalancesUseCase;
import com.jclinical.core.notifications.NotificationPublisherPort;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CreditAccountNotificationSchedulerTest {

    @SuppressWarnings({"unchecked", "rawtypes"})
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ManageOpeningBalancesUseCase openingBalances = mock(ManageOpeningBalancesUseCase.class);
    private final NotificationPublisherPort publisher = mock(NotificationPublisherPort.class);
    private final CreditAccountNotificationScheduler scheduler =
            new CreditAccountNotificationScheduler(jdbc, openingBalances, publisher);

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void publishesCreditAlertsForEachClinic() {
        UUID clinic = UUID.randomUUID();
        UUID account = UUID.randomUUID();
        when(jdbc.query(anyString(), any(RowMapper.class))).thenReturn(List.of(clinic));
        var alert = new CreditAccountAlert(account, "Tarjeta Oro", CreditAccountAlert.AlertType.PAYMENT_DUE,
                LocalDate.now(), 2, "high", "Pago cercano", "Pagar esta semana");
        when(openingBalances.listCreditAccountAlerts(eq(clinic), any(LocalDate.class), eq(7))).thenReturn(List.of(alert));

        scheduler.publishCreditAlerts();

        var captor = org.mockito.ArgumentCaptor.forClass(NotificationPublisherPort.NotificationCommand.class);
        verify(publisher).publish(captor.capture());
        assertEquals(clinic, captor.getValue().clinicId());
        assertEquals("CONTABILIDAD", captor.getValue().sourceModule());
        assertEquals("HIGH", captor.getValue().severity());
        assertEquals("Pago cercano", captor.getValue().title());
        assertEquals("/contabilidad/bancos/" + account, captor.getValue().actionPath());
        verify(openingBalances).listCreditAccountAlerts(eq(clinic), any(LocalDate.class), eq(7));
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void publishesNothingForClinicsWithoutCreditAlerts() {
        UUID clinic = UUID.randomUUID();
        when(jdbc.query(anyString(), any(RowMapper.class))).thenReturn(List.of(clinic));
        when(openingBalances.listCreditAccountAlerts(eq(clinic), any(LocalDate.class), eq(7))).thenReturn(List.of());

        scheduler.publishCreditAlerts();

        verify(publisher, never()).publish(any());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void swallowsJdbcFailureAndDoesNotPublish() {
        when(jdbc.query(anyString(), any(RowMapper.class))).thenThrow(new IllegalStateException("database unavailable"));

        scheduler.publishCreditAlerts();

        verify(publisher, never()).publish(any());
        verify(openingBalances, never()).listCreditAccountAlerts(any(UUID.class), any(LocalDate.class), eq(7));
    }
}
