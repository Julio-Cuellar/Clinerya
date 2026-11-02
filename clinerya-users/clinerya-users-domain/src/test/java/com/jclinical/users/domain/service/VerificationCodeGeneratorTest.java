package com.jclinical.users.domain.service;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VerificationCodeGeneratorTest {

    @Test
    void generatesSixUppercaseAlphanumericCharacters() {
        for (int i = 0; i < 200; i++) {
            String code = VerificationCodeGenerator.generate();

            assertEquals(6, code.length());
            assertTrue(code.matches("[A-Z0-9]{6}"), "Codigo con caracteres invalidos: " + code);
        }
    }

    @Test
    void generatesDifferentCodesAcrossCalls() {
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            codes.add(VerificationCodeGenerator.generate());
        }

        assertTrue(codes.size() > 90, "Se esperaban codigos mayormente distintos, hubo " + codes.size());
    }
}
