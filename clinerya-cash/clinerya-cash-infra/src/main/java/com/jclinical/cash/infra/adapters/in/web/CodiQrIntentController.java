package com.jclinical.cash.infra.adapters.in.web;

import com.jclinical.cash.infra.adapters.in.web.dto.CodiQrAttemptResponse;
import com.jclinical.cash.infra.adapters.in.web.dto.CodiQrResponse;
import com.jclinical.cash.infra.adapters.in.web.dto.CreateCodiQrRequest;
import com.jclinical.cash.infra.config.CodiQrIntentService;
import com.jclinical.users.infra.security.CurrentUserResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/clinics/{clinicId}")
@RequiredArgsConstructor
public class CodiQrIntentController {

    private final CodiQrIntentService codiQrIntentService;
    private final CurrentUserResolver currentUserResolver;

    @PostMapping("/tickets/{ticketId}/codi-qr")
    public ResponseEntity<CodiQrResponse> createCodiQr(
            @PathVariable UUID clinicId,
            @PathVariable UUID ticketId,
            @RequestBody CreateCodiQrRequest request) {
        return ResponseEntity.ok(codiQrIntentService.createQr(
                currentUserResolver.getCurrentUserId(), clinicId, ticketId,
                request == null ? null : request.staffId(), request == null ? null : request.bankAccountId(),
                request == null ? null : request.amount()));
    }

    @GetMapping("/tickets/{ticketId}/codi-qr")
    public ResponseEntity<CodiQrResponse> getCodiQrStatus(
            @PathVariable UUID clinicId,
            @PathVariable UUID ticketId) {
        return ResponseEntity.ok(codiQrIntentService.getQrStatus(
                currentUserResolver.getCurrentUserId(), clinicId, ticketId));
    }

    @GetMapping("/payments/codi-attempts")
    public ResponseEntity<List<CodiQrAttemptResponse>> listCodiAttempts(@PathVariable UUID clinicId) {
        return ResponseEntity.ok(codiQrIntentService.listAttempts(currentUserResolver.getCurrentUserId(), clinicId));
    }
}
