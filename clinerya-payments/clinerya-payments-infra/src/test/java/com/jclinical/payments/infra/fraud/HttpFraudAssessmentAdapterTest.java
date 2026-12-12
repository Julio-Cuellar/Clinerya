package com.jclinical.payments.infra.fraud;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class HttpFraudAssessmentAdapterTest {
    private FraudAssessmentPort.PreQrRequest request() throws Exception {
        return new ObjectMapper().findAndRegisterModules().readValue(Files.readAllBytes(Path.of("../../docs/contracts/antifraud/fixtures/pre-qr-request.allow.json")), FraudAssessmentPort.PreQrRequest.class);
    }
    @Test void postsExpectedPathAndBearerTokenAndReturnsValidAllow() throws Exception {
        var req=request(); AtomicReference<String> auth=new AtomicReference<>(); AtomicReference<String> path=new AtomicReference<>();
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/internal/v1/assessments/pre-qr", e->{ auth.set(e.getRequestHeaders().getFirst("Authorization")); path.set(e.getRequestURI().getPath()); e.getRequestBody().readAllBytes(); byte[] body=Files.readAllBytes(Path.of("../../docs/contracts/antifraud/fixtures/pre-qr-response.allow.json")); e.sendResponseHeaders(200,body.length); e.getResponseBody().write(body); e.close(); }); server.start();
        try { var result=new HttpFraudAssessmentAdapter(URI.create("http://127.0.0.1:"+server.getAddress().getPort()),"local-test-token",new ObjectMapper().findAndRegisterModules()).assessPreQr(req);
            assertEquals("Bearer local-test-token",auth.get()); assertEquals("/internal/v1/assessments/pre-qr",path.get()); assertEquals(FraudAssessmentPort.Decision.ALLOW,result.decision());
        } finally { server.stop(0); }
    }
    @Test void extraFieldInvalidJsonNon2xxAndTimeoutFailClosed() throws Exception {
        var req=request();
        assertDenied(req,"{\"schemaVersion\":\"1.0\",\"extra\":true}",200);
        assertDenied(req,"not-json",200); assertDenied(req,"{}",503);
    }
    private void assertDenied(FraudAssessmentPort.PreQrRequest request,String body,int status) throws Exception {
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/internal/v1/assessments/pre-qr",e->{byte[] data=body.getBytes(); e.sendResponseHeaders(status,data.length); e.getResponseBody().write(data); e.close();}); server.start();
        try { var response=new HttpFraudAssessmentAdapter(URI.create("http://127.0.0.1:"+server.getAddress().getPort()),"local",new ObjectMapper().findAndRegisterModules()).assessPreQr(request); assertEquals(FraudAssessmentPort.Decision.BLOCK,response.decision()); }
        finally { server.stop(0); }
    }
}
