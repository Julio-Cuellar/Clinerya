package com.jclinical.users.infra.adapters.in.web;

import com.jclinical.core.plan.PlanFeatureNotIncludedException;
import com.jclinical.core.plan.PlanLimitExceededException;
import com.jclinical.core.plan.PlanReadOnlyException;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.PlatformAccessDeniedException;
import com.jclinical.core.security.RecipientVerificationRequiredException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    @ExceptionHandler(ClinicAccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleClinicAccessDeniedException(ClinicAccessDeniedException ex) {
        log.warn("Acceso denegado: {}", ex.getMessage());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", 403);
        body.put("error", "Forbidden");
        body.put("message", ex.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body);
    }

    @ExceptionHandler(PlatformAccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handlePlatformAccessDeniedException(PlatformAccessDeniedException ex) {
        log.warn("Acceso de plataforma denegado: {}", ex.getMessage());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", 403);
        body.put("error", "Forbidden");
        body.put("message", ex.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body);
    }

    @ExceptionHandler(RecipientVerificationRequiredException.class)
    public ResponseEntity<Map<String, Object>> handleRecipientVerificationRequiredException(
            RecipientVerificationRequiredException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", HttpStatus.PRECONDITION_REQUIRED.value());
        body.put("error", "Precondition Required");
        body.put("code", "RECIPIENT_VERIFICATION_REQUIRED");
        body.put("message", ex.getMessage());
        return ResponseEntity.status(HttpStatus.PRECONDITION_REQUIRED).body(body);
    }

    @ExceptionHandler(PlanLimitExceededException.class)
    public ResponseEntity<Map<String, Object>> handlePlanLimitExceeded(PlanLimitExceededException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", HttpStatus.CONFLICT.value());
        body.put("error", "Conflict");
        body.put("code", "PLAN_LIMIT_EXCEEDED");
        body.put("limitType", ex.limitType().name());
        body.put("limit", ex.limit());
        body.put("current", ex.current());
        body.put("message", ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    @ExceptionHandler(PlanReadOnlyException.class)
    public ResponseEntity<Map<String, Object>> handlePlanReadOnly(PlanReadOnlyException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", HttpStatus.CONFLICT.value());
        body.put("error", "Conflict");
        body.put("code", "PLAN_LAPSED_READ_ONLY");
        body.put("message", ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    @ExceptionHandler(PlanFeatureNotIncludedException.class)
    public ResponseEntity<Map<String, Object>> handlePlanFeatureNotIncluded(PlanFeatureNotIncludedException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", HttpStatus.CONFLICT.value());
        body.put("error", "Conflict");
        body.put("code", "PLAN_FEATURE_NOT_INCLUDED");
        body.put("permission", ex.permission().name());
        body.put("requiredPlan", ex.requiredPlan().name());
        body.put("message", ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalArgumentException(IllegalArgumentException ex) {
        log.warn("Error en validación de argumentos: {}", ex.getMessage());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", 400);
        body.put("error", "Bad Request");
        body.put("message", ex.getMessage());
        return ResponseEntity.badRequest().body(body);
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalStateException(IllegalStateException ex) {
        log.warn("Error en estado ilegal: {}", ex.getMessage());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", 400);
        body.put("error", "Bad Request");
        body.put("message", ex.getMessage());
        return ResponseEntity.badRequest().body(body);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleGenericException(Exception ex) {
        log.error("Excepción interna no controlada: ", ex);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", 500);
        body.put("error", "Internal Server Error");
        // El detalle completo se conserva en el log del servidor, nunca en la respuesta HTTP.
        body.put("message", "Ocurrió un error interno. Intenta nuevamente más tarde.");
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
    }
}
