package com.jclinical.payments.infra.fraud;

import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.fraud.FraudContractIds;
import com.jclinical.payments.domain.fraud.PatientHmac;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class FraudAssessmentContractTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private Path fixtures() { return Path.of("../../docs/contracts/antifraud/fixtures").normalize(); }
    @Test void everyFixtureRoundTripsStrictly() throws Exception {
        for (String name : new String[]{"pre-qr-request.allow.json","pre-qr-request.block.json","pre-qr-request.review.json","pre-qr-request.one-cent.json"}) roundTrip(name, FraudAssessmentPort.PreQrRequest.class);
        for (String name : new String[]{"pre-qr-response.allow.json","pre-qr-response.block.json","pre-qr-response.review.json"}) roundTrip(name, FraudAssessmentPort.PreQrResponse.class);
        for (String name : new String[]{"fraud-assessment-requested.allow.json","fraud-assessment-requested.block.json","fraud-assessment-requested.review.json"}) roundTrip(name, FraudAssessmentPort.FraudAssessmentRequested.class);
        for (String name : new String[]{"fraud-assessment-completed.allow.json","fraud-assessment-completed.block.json","fraud-assessment-completed.review.json"}) roundTrip(name, FraudAssessmentPort.FraudAssessmentCompleted.class);
    }
    private <T> void roundTrip(String file, Class<T> type) throws Exception {
        ObjectMapper strict = mapper.copy().enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES);
        byte[] bytes=Files.readAllBytes(fixtures().resolve(file)); T value=strict.readValue(bytes,type);
        assertEquals(value, strict.readValue(strict.writeValueAsBytes(value),type),file);
    }
    @Test void requestEnforcesMxnLongCentAndFixturePseudonym() throws Exception {
        var request=mapper.readValue(Files.readAllBytes(fixtures().resolve("pre-qr-request.one-cent.json")), FraudAssessmentPort.PreQrRequest.class);
        assertEquals(1L, request.amountCents()); assertEquals("MXN",request.currency());
        var encoded=mapper.readTree(mapper.writeValueAsBytes(request));
        assertEquals(1, encoded.get("amountCents").asLong());
        assertFalse(encoded.has("amount_cents"));
        assertEquals("d47fa2a6db32613347f906babf5a64373fce80dfb5e5741ab304c53822e46cd3",request.patientHmac());
    }
    @Test void matchesReadmeUuidV5AndPatientHmacVectors() {
        assertEquals("2dde88c7-7550-5d7e-9377-32e73e066256", FraudContractIds.preQrAssessmentId(java.util.UUID.fromString("9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d")).toString());
        assertEquals("d47fa2a6db32613347f906babf5a64373fce80dfb5e5741ab304c53822e46cd3",
                PatientHmac.calculate("clinerya-antifraud-test-hmac-secret-v1", java.util.UUID.fromString("2c8e1a40-1111-4444-8888-1234567890ab"), java.util.UUID.fromString("c4d5e6f7-4444-4444-8888-1234567890aa")));
    }
    @Test void rejectsMissingAndUnknownFields() {
        ObjectMapper strict=mapper.copy().enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES);
        assertThrows(Exception.class,()->strict.readValue("{}",FraudAssessmentPort.PreQrResponse.class));
        assertThrows(Exception.class,()->strict.readValue("{\"extra\":true}",FraudAssessmentPort.PreQrResponse.class));
    }
}
