package com.jxl.ai.intelliconf.invitation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InvitationRateLimiterTest {

    @Test
    void limitsEachConferenceAndIpKey() {
        InvitationGatewayProperties properties = new InvitationGatewayProperties();
        properties.setMaxRequestsPerMinute(2);
        InvitationRateLimiter limiter = new InvitationRateLimiter(properties);
        assertTrue(limiter.tryAcquire("1:127.0.0.1"));
        assertTrue(limiter.tryAcquire("1:127.0.0.1"));
        assertFalse(limiter.tryAcquire("1:127.0.0.1"));
        assertTrue(limiter.tryAcquire("2:127.0.0.1"));
    }
}
