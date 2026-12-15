package com.jxl.ai.intelliconf.invitation;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Data
@Component
@ConfigurationProperties(prefix = "invitation.gateway")
public class InvitationGatewayProperties {

    private String baseUrl = "http://127.0.0.1:8766";
    private String adminUrl = "http://127.0.0.1:8766";
    private String publicApiBaseUrl = "";
    private int connectTimeoutMs = 3000;
    private int readTimeoutMs = 120000;
    private int maxRequestsPerMinute = 20;
    private List<String> allowedOriginPatterns = new ArrayList<>(List.of("*"));
}
