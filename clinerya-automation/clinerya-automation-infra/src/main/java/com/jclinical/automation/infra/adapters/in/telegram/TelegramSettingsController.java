package com.jclinical.automation.infra.adapters.in.telegram;

import com.jclinical.automation.domain.telegram.TelegramSettingsService;
import com.jclinical.users.infra.security.CurrentUserResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Endpoints de configuración de Telegram; el token solo se acepta en el cuerpo de escritura. */
@RestController
@RequestMapping("/api/v1/clinics/{clinicId}/automation/settings/telegram")
@RequiredArgsConstructor
public class TelegramSettingsController {
    private final TelegramSettingsService service;
    private final CurrentUserResolver currentUser;
    @GetMapping public TelegramSettingsService.TelegramSettingsView get(@PathVariable UUID clinicId) {
        return service.get(currentUser.getCurrentUserId(), clinicId);
    }
    @PutMapping("/credentials") public TelegramSettingsService.TelegramSettingsView credentials(
            @PathVariable UUID clinicId, @RequestBody Credentials body) {
        if (body == null) throw new IllegalArgumentException("Falta el cuerpo de la petición.");
        return service.saveCredentials(currentUser.getCurrentUserId(), clinicId, body.botToken());
    }
    @PostMapping("/connect") public TelegramSettingsService.TelegramSettingsView connect(@PathVariable UUID clinicId) {
        return service.connect(currentUser.getCurrentUserId(), clinicId);
    }
    @PostMapping("/test-connection") public TelegramSettingsService.ConnectionTest test(@PathVariable UUID clinicId) {
        return service.testConnection(currentUser.getCurrentUserId(), clinicId);
    }
    @PostMapping("/webhook-key") public TelegramSettingsService.TelegramSettingsView rotate(@PathVariable UUID clinicId) {
        return service.rotateWebhookKey(currentUser.getCurrentUserId(), clinicId);
    }
    @DeleteMapping public void delete(@PathVariable UUID clinicId) { service.delete(currentUser.getCurrentUserId(), clinicId); }
    public record Credentials(String botToken) {}
}
