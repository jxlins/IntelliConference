package com.jxl.ai.intelliconf.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jxl.ai.intelliconf.common.biz.user.UserContext;
import com.jxl.ai.intelliconf.common.biz.user.UserInfoDTO;
import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.dao.mapper.ConferenceMapper;
import com.jxl.ai.intelliconf.dto.req.ConferencePageRepDTO;
import com.jxl.ai.intelliconf.dto.resp.ConferencePageRespDTO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConferenceServiceImplPageTest {

    @AfterEach
    void clearUserContext() {
        UserContext.removeUser();
    }

    @Test
    void pageUsesAuthenticatedIdAndLegacyUsernameInsteadOfClientOwner() {
        ConferenceMapper mapper = mock(ConferenceMapper.class);
        ConferenceServiceImpl service = mock(ConferenceServiceImpl.class, CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        UserContext.setUser(UserInfoDTO.builder().userId("42").username("admin").build());

        ConferencePageRepDTO request = new ConferencePageRepDTO();
        request.setCreateUser("another-user");
        request.setCreatorUsername("forged-admin");
        Page<ConferencePageRespDTO> result = new Page<>();
        when(mapper.pageConference(any())).thenReturn(result);

        assertSame(result, service.pageConference(request));
        assertEquals("42", request.getCreateUser());
        assertEquals("admin", request.getCreatorUsername());
        verify(mapper).pageConference(request);
    }

    @Test
    void pageRequiresAuthenticatedContext() {
        ConferenceServiceImpl service = mock(ConferenceServiceImpl.class, CALLS_REAL_METHODS);
        assertThrows(ClientException.class, () -> service.pageConference(new ConferencePageRepDTO()));
    }
}
