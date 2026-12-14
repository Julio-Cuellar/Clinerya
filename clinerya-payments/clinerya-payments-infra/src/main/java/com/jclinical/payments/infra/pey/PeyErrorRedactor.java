package com.jclinical.payments.infra.pey;

import java.util.regex.Pattern;

/** Redacta diagnósticos de Pey antes de registrarlos o guardarlos como evidencia. */
public final class PeyErrorRedactor {
    private static final Pattern SENSITIVE_JSON = Pattern.compile(
            "(?i)(\\\"(?:qrString|qr|qrImage|qr_payload|image|apiKey|authorization|phone\\w*|clabe|token|password|chargeId|pey_charge_id)\\\"\\s*:\\s*)(\\\"(?:\\\\.|[^\\\"])*\\\"|[^,}\\s]+)");
    private static final Pattern EMAIL = Pattern.compile("(?i)\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b");
    private static final Pattern LONG_DIGITS = Pattern.compile("(?<!\\d)\\d{8,}(?!\\d)");
    private static final Pattern CLABE = Pattern.compile("(?<!\\d)\\d{18}(?!\\d)");
    private static final int MAX_LENGTH = 300;

    private PeyErrorRedactor() { }

    /** Devuelve una línea de hasta 300 caracteres; también oculta valores secretos conocidos por el llamador. */
    public static String redact(String value, String... knownSecrets) {
        if (value == null || value.isBlank()) return value;
        String redacted = value.replaceAll("[\\r\\n\\t]+", " ").replaceAll("\\s{2,}", " ");
        for (String secret : knownSecrets) {
            if (secret != null && !secret.isBlank()) redacted = redacted.replace(secret, "[REDACTADO]");
        }
        redacted = SENSITIVE_JSON.matcher(redacted).replaceAll("$1\\\"[REDACTADO]\\\"");
        redacted = EMAIL.matcher(redacted).replaceAll("[CORREO]");
        redacted = CLABE.matcher(redacted).replaceAll("[CLABE]");
        redacted = LONG_DIGITS.matcher(redacted).replaceAll("[DATO_NUMERICO]");
        return redacted.length() <= MAX_LENGTH ? redacted : redacted.substring(0, MAX_LENGTH);
    }
}
