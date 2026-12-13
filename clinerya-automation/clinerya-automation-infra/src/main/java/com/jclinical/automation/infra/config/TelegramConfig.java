package com.jclinical.automation.infra.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.automation.domain.ports.out.TelegramReadinessPort;
import com.jclinical.automation.domain.telegram.TelegramBotPort;
import com.jclinical.automation.domain.telegram.TelegramSettingsRepositoryPort;
import com.jclinical.automation.domain.telegram.TelegramSettingsService;
import com.jclinical.automation.infra.adapters.out.persistence.JdbcTelegramSettingsRepository;
import com.jclinical.automation.infra.adapters.out.telegram.TelegramBotApi;
import com.jclinical.automation.infra.adapters.out.telegram.TelegramOutboundSender;
import com.jclinical.automation.domain.telegram.TelegramLinksPort;
import com.jclinical.automation.infra.adapters.out.persistence.JdbcTelegramLinks;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.core.security.crypto.FieldCipher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;

/** Wiring del canal de Telegram, separado de la configuración general de automatización. */
@Configuration
public class TelegramConfig {
    @Bean TelegramSettingsRepositoryPort telegramSettingsRepository(JdbcTemplate jdbc,
            @org.springframework.beans.factory.annotation.Qualifier("automationFieldCipher") FieldCipher cipher) {
        return new JdbcTelegramSettingsRepository(jdbc, cipher);
    }
    /** Reloj del canal de Telegram (el resto de Automation crea el suyo localmente). */
    @Bean Clock telegramClock() { return Clock.systemDefaultZone(); }
    @Bean TelegramLinksPort telegramLinks(JdbcTemplate jdbc) { return new JdbcTelegramLinks(jdbc); }
    @Bean TelegramBotApi telegramBotApi(ObjectMapper json,
            @Value("${app.automation.telegram.base-url:${TELEGRAM_BASE_URL:https://api.telegram.org}}") String baseUrl) {
        org.springframework.http.client.SimpleClientHttpRequestFactory factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(java.time.Duration.ofSeconds(3));
        factory.setReadTimeout(java.time.Duration.ofSeconds(10));
        return new TelegramBotApi(RestClient.builder().requestFactory(factory).build(), json, baseUrl);
    }
    @Bean com.jclinical.automation.domain.telegram.TelegramOutboundPort telegramOutboundSender(
            TelegramSettingsRepositoryPort settings, TelegramLinksPort links, TelegramBotPort bot, ObjectMapper json) {
        return new TelegramOutboundSender(settings, links, (TelegramBotApi) bot, json);
    }
    @Bean TelegramSettingsService telegramSettingsService(TelegramSettingsRepositoryPort repository, TelegramBotPort bot,
            StaffPermissionCheckerPort permissions, Clock clock,
            @Value("${app.public-base-url:${APP_PUBLIC_BASE_URL:http://localhost:8080}}") String origin) {
        SecureRandom secureRandom = new SecureRandom();
        return new TelegramSettingsService(repository, bot, permissions,
                () -> Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(secureRandom)), clock, origin);
    }
    @Bean
    TelegramReadinessPort telegramReadinessPort(TelegramSettingsService service) { return service::isVerified; }
    private static byte[] randomBytes(SecureRandom random) { byte[] bytes = new byte[32]; random.nextBytes(bytes); return bytes; }
}
