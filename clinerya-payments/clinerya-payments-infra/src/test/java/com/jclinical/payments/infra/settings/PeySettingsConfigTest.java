package com.jclinical.payments.infra.settings;

import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import com.jclinical.payments.domain.account.PeyCredentials;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.settings.ManagePeySettingsUseCase.Credentials;
import com.jclinical.payments.domain.settings.PeyConnectionCheckPort;
import com.jclinical.payments.domain.settings.PeySettingsAuditPort;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.CannotSerializeTransactionException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PeySettingsConfigTest {

    @Test
    void configCommitsBeforeInvalidatingAndGeneratesSecureFormatForEachRotation() throws Exception {
        UUID clinic = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        var dataSource = mock(DataSource.class);
        var connection = mock(Connection.class);
        when(dataSource.getConnection()).thenReturn(connection);
        var credentialsPort = mock(ClinicPeyCredentialsPort.class);
        var clients = mock(PeyClientProvider.class);
        var credentials = new AtomicReference<PeyCredentials>();
        when(credentialsPort.findByClinic(clinic)).thenAnswer(call -> java.util.Optional.ofNullable(credentials.get()));
        doAnswer(call -> {
            credentials.set(call.getArgument(0));
            return null;
        }).when(credentialsPort).save(any(), eq(user));

        var service = new PeySettingsConfig().peySettings(new DataSourceTransactionManager(dataSource), credentialsPort,
                mock(ClinicPeyAccountPort.class), clients, mock(PeySettingsAuditPort.class),
                apiKey -> PeyConnectionCheckPort.Status.OK, (userId, clinicId) -> true, id -> List.of());

        var initial = service.updateCredentials(user, clinic, new Credentials("pey_test_transaction", null));
        var order = inOrder(connection, clients);
        order.verify(connection).commit();
        order.verify(clients).invalidate(clinic);
        var rotated = service.rotateWebhookKey(user, clinic);
        assertThat(rotated.webhookPath()).isNotEqualTo(initial.webhookPath());
        var saved = ArgumentCaptor.forClass(PeyCredentials.class);
        verify(credentialsPort, times(2)).save(saved.capture(), eq(user));
        assertThat(saved.getAllValues()).allSatisfy(c -> assertThat(c.webhookKey()).matches("[A-Za-z0-9_-]{43}"));
    }

    @Test
    void configRollsBackWhenAuditFailsAndLeavesCacheAlone() throws Exception {
        var dataSource = mock(DataSource.class);
        var connection = mock(Connection.class);
        when(dataSource.getConnection()).thenReturn(connection);
        var clients = mock(PeyClientProvider.class);
        var audit = mock(PeySettingsAuditPort.class);
        doThrow(new IllegalStateException("bitácora de prueba no disponible")).when(audit)
                .record(any(), any(), any(), any());

        var service = new PeySettingsConfig().peySettings(new DataSourceTransactionManager(dataSource),
                mock(ClinicPeyCredentialsPort.class), mock(ClinicPeyAccountPort.class), clients, audit,
                apiKey -> PeyConnectionCheckPort.Status.OK, (userId, clinicId) -> true, id -> List.of());

        assertThatIllegalStateException().isThrownBy(() -> service.rotateWebhookKey(UUID.randomUUID(), UUID.randomUUID()));
        verify(connection).rollback();
        verifyNoInteractions(clients);
    }

    @Test
    void configReportsARejectedSerializableCommitAsAConflictAndLeavesCacheAlone() throws Exception {
        var dataSource = mock(DataSource.class);
        var connection = mock(Connection.class);
        when(dataSource.getConnection()).thenReturn(connection);
        doThrow(new SQLException("conflicto de prueba", "40001")).when(connection).commit();
        var clients = mock(PeyClientProvider.class);
        var service = new PeySettingsConfig().peySettings(new DataSourceTransactionManager(dataSource),
                mock(ClinicPeyCredentialsPort.class), mock(ClinicPeyAccountPort.class), clients,
                mock(PeySettingsAuditPort.class), apiKey -> PeyConnectionCheckPort.Status.OK,
                (userId, clinicId) -> true, id -> List.of());

        assertThatExceptionOfType(CannotSerializeTransactionException.class)
                .isThrownBy(() -> service.rotateWebhookKey(UUID.randomUUID(), UUID.randomUUID()));
        verifyNoInteractions(clients);
    }
}
