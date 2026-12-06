package com.jclinical.notifications.infra;

import com.jclinical.notifications.domain.model.Notification;
import com.jclinical.notifications.domain.ports.in.ManageNotificationsUseCase;
import com.jclinical.notifications.infra.adapters.in.web.NotificationController;
import com.jclinical.notifications.infra.adapters.out.persistence.NotificationEntity;
import com.jclinical.notifications.infra.adapters.out.persistence.SqlNotificationRepository;
import com.jclinical.notifications.infra.adapters.out.persistence.SpringDataNotificationRepository;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationInfraAdaptersTest {

    @Mock ManageNotificationsUseCase notifications;
    @Mock CurrentUserResolver currentUser;
    @Mock SpringDataNotificationRepository springRepository;
    @InjectMocks NotificationController controller;
    @InjectMocks SqlNotificationRepository repository;

    @Test
    void listsNotificationsAndMapsUnreadCount() {
        UUID clinicId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        var notification = notification(clinicId);
        when(currentUser.getCurrentUserId()).thenReturn(actorId);
        when(notifications.list(clinicId, actorId, true, 10))
                .thenReturn(new ManageNotificationsUseCase.NotificationList(List.of(notification), 3));

        var response = controller.list(clinicId, true, 10);

        assertEquals(3, response.getBody().unreadCount());
        assertEquals(notification.getId(), response.getBody().items().getFirst().id());
        assertEquals("Appointment", response.getBody().items().getFirst().title());
        verify(notifications).list(clinicId, actorId, true, 10);
    }

    @Test
    void marksOneOrAllNotificationsRead() {
        UUID clinicId = UUID.randomUUID();
        UUID notificationId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        var notification = notification(clinicId);
        when(currentUser.getCurrentUserId()).thenReturn(actorId);
        when(notifications.markRead(clinicId, actorId, notificationId)).thenReturn(notification);

        assertEquals(notification.getId(), controller.markRead(clinicId, notificationId).getBody().id());
        assertEquals(204, controller.markAllRead(clinicId).getStatusCode().value());
        verify(notifications).markAllRead(clinicId, actorId);
    }

    @Test
    void savesFindsPagesCountsAndMarksRepositoryNotificationsRead() {
        UUID clinicId = UUID.randomUUID();
        UUID notificationId = UUID.randomUUID();
        var notification = notification(clinicId);
        notification.setId(notificationId);
        when(springRepository.save(any(NotificationEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(springRepository.findByClinicIdAndId(clinicId, notificationId)).thenReturn(Optional.of(entity(notification)));
        when(springRepository.findByClinicIdAndSourceModuleAndSourceKey(clinicId, "agenda", "event-1"))
                .thenReturn(Optional.of(entity(notification)));
        when(springRepository.findVisibleByClinic(eq(clinicId), eq(false), any(LocalDateTime.class), any()))
                .thenReturn(List.of(entity(notification)));
        when(springRepository.countUnreadByClinic(eq(clinicId), any(LocalDateTime.class))).thenReturn(4L);

        Notification saved = repository.save(notification);
        assertEquals(notificationId, saved.getId());
        assertEquals(notification.getTitle(), saved.getTitle());
        assertEquals(notificationId, repository.findByClinicIdAndId(clinicId, notificationId).orElseThrow().getId());
        assertEquals(notificationId, repository.findByClinicIdAndSourceKey(clinicId, "agenda", "event-1").orElseThrow().getId());
        assertEquals(List.of(notificationId), repository.findByClinicId(clinicId, false, 25).stream().map(Notification::getId).toList());
        assertEquals(4, repository.countUnreadByClinicId(clinicId));
        repository.markAllRead(clinicId);
        verify(springRepository).markAllRead(eq(clinicId), any(LocalDateTime.class));
    }

    private Notification notification(UUID clinicId) {
        return Notification.builder().id(UUID.randomUUID()).clinicId(clinicId).sourceModule("agenda")
                .sourceKey("event-1").severity("INFO").title("Appointment").message("Updated")
                .actionPath("/appointments").createdAt(LocalDateTime.now()).build();
    }

    private NotificationEntity entity(Notification notification) {
        return NotificationEntity.builder().id(notification.getId()).clinicId(notification.getClinicId())
                .sourceModule(notification.getSourceModule()).sourceKey(notification.getSourceKey())
                .severity(notification.getSeverity()).title(notification.getTitle()).message(notification.getMessage())
                .actionPath(notification.getActionPath()).createdAt(notification.getCreatedAt())
                .expiresAt(notification.getExpiresAt()).readAt(notification.getReadAt()).build();
    }
}
