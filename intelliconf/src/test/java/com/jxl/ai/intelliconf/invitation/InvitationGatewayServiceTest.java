package com.jxl.ai.intelliconf.invitation;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InvitationGatewayServiceTest {

    private HttpServer server;
    private InvitationGatewayService service;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/eligibility", exchange -> json(exchange,
                "{\"eligible\":true,\"paper_number\":\"AI-001\",\"paper_title\":\"Accepted Paper\"}"));
        server.createContext("/api/generate", exchange -> {
            byte[] pdf = "%PDF-1.4\n%%EOF".getBytes(StandardCharsets.US_ASCII);
            exchange.getResponseHeaders().set("Content-Type", "application/pdf");
            exchange.sendResponseHeaders(200, pdf.length);
            exchange.getResponseBody().write(pdf);
            exchange.close();
        });
        server.start();

        InvitationGatewayProperties properties = new InvitationGatewayProperties();
        properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        ConferenceInvitationConfigDO config = new ConferenceInvitationConfigDO();
        config.setConferenceId(9L);
        config.setGeneratorConferenceId(3L);
        config.setEnabled(1);
        config.setPublicApiKey("public-key");
        config.setDelFlag(0);
        ConferenceInvitationConfigMapper mapper = mock(ConferenceInvitationConfigMapper.class);
        when(mapper.selectOne(any())).thenReturn(config);
        service = new InvitationGatewayService(mapper, properties);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void proxiesEligibilityAndPdf() {
        InvitationLookupReqDTO request = new InvitationLookupReqDTO();
        request.setAuthorName("Alice");
        request.setPaperId("AI-001");
        InvitationEligibilityRespDTO eligibility = service.publicEligibility(9L, "public-key", request);
        assertTrue(eligibility.getEligible());
        assertEquals("Accepted Paper", eligibility.getPaperTitle());
        assertArrayEquals("%PDF-1.4\n%%EOF".getBytes(StandardCharsets.US_ASCII),
                service.publicPdf(9L, "public-key", request));
    }

    @Test
    void rejectsInvalidPublicKey() {
        InvitationLookupReqDTO request = new InvitationLookupReqDTO();
        request.setAuthorName("Alice");
        request.setPaperId("AI-001");
        InvitationGatewayException error = assertThrows(InvitationGatewayException.class,
                () -> service.publicEligibility(9L, "wrong", request));
        assertEquals(401, error.getStatus().value());
    }

    private void json(HttpExchange exchange, String value) throws IOException {
        byte[] body = value.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }
}
