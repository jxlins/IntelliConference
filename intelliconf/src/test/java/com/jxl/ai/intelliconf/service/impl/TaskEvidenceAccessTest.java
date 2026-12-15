package com.jxl.ai.intelliconf.service.impl;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.dao.entity.ConfTaskDO;
import com.jxl.ai.intelliconf.dao.entity.ConferenceDO;
import com.jxl.ai.intelliconf.dao.mapper.ConfTaskAttachmentMapper;
import com.jxl.ai.intelliconf.dao.mapper.ConfTaskMapper;
import com.jxl.ai.intelliconf.dao.mapper.ConferenceMapper;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import com.jxl.ai.intelliconf.service.ConferencePermissionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TaskEvidenceAccessTest {
    @Mock ConferenceMapper conferences;
    @Mock ConfTaskMapper tasks;
    @Mock ConferenceMemberRoleService members;
    @Mock ConferencePermissionService permissions;
    @Mock ConfTaskAttachmentMapper files;
    @InjectMocks ConferenceTaskAttachmentServiceImpl service;

    @Test
    void allowsAssignedMemberAndProtectsClosedEvidence() {
        when(conferences.selectById(1L)).thenReturn(new ConferenceDO());
        var task = ConfTaskDO.builder().id(10L).principalUserId(3L).taskCode("FINAL_READINESS_CHECK").build();
        when(tasks.selectOne(any())).thenReturn(task);
        assertTrue(service.listAttachments(1L, 10L, "3").isEmpty());
        verify(members).requireMember(1L, "3");
        verifyNoInteractions(permissions);
        assertThrows(ClientException.class, () -> service.listAttachments(1L, 10L, "4"));
        task.setTaskStatus("COMPLETED");
        assertThrows(ClientException.class, () -> service.deleteAttachment(1L, 10L, 9L, "3"));
        verify(files, never()).deleteById(9L);
    }
}
