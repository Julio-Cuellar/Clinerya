package com.jclinical.notifications.infra.config;

import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.notifications.domain.ports.in.ManageNotificationsUseCase;
import com.jclinical.notifications.domain.ports.out.NotificationRepositoryPort;
import com.jclinical.notifications.domain.service.BillingNotificationService;
import com.jclinical.notifications.domain.service.NotificationService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class NotificationDomainConfig {

    @Bean
    public NotificationService notificationService(NotificationRepositoryPort repository,
                                                  StaffPermissionCheckerPort permissionChecker) {
        return new NotificationService(repository, permissionChecker);
    }

    /** Avisos de cobro de la suscripción (CLINYA-30); publica por el caso de uso transaccional de notificaciones. */
    @Bean
    public BillingNotificationService billingNotificationService(ManageNotificationsUseCase notifications) {
        return new BillingNotificationService(notifications);
    }
}
