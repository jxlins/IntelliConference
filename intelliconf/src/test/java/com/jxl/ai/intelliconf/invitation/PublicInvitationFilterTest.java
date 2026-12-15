package com.jxl.ai.intelliconf.invitation;

import com.jxl.ai.intelliconf.common.biz.user.UserTransmitFilter;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class PublicInvitationFilterTest {

    @Test
    void publicInvitationApiDoesNotRequireLoginToken() throws Exception {
        UserTransmitFilter filter = new UserTransmitFilter(mock(StringRedisTemplate.class));
        MockHttpServletRequest request = new MockHttpServletRequest("POST",
                "/api/public/invitations/1/pdf");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean invoked = new AtomicBoolean();
        FilterChain chain = (req, resp) -> invoked.set(true);
        filter.doFilter(request, response, chain);
        assertTrue(invoked.get());
    }
}
