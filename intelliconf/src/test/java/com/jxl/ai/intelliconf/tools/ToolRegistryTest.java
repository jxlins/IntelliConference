package com.jxl.ai.intelliconf.tools;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.dao.entity.ConfTaskDO;
import com.jxl.ai.intelliconf.dao.mapper.ConfTaskMapper;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ToolRegistryTest {
    private final ConferenceMemberRoleService members = mock(ConferenceMemberRoleService.class);
    private final ConfTaskMapper tasks = mock(ConfTaskMapper.class);
    @org.junit.jupiter.api.BeforeEach
    void openConference() {
        when(tasks.toolConferenceOpen(1L)).thenReturn(1);
    }

    private final ToolRegistry registry = new ToolRegistry(members, tasks, "SEAL");

    @Test
    void enforcesOwnerAndAvailability() {
        assertTrue(registry.available(1L, "5", null).isEmpty());
        when(members.isOrganizer(1L, "5")).thenReturn(true);
        assertEquals(5, registry.available(1L, "5", null).size());
        assertEquals("Program", registry.open(1L,"5",null,"DELIVERY").route());
        assertEquals("Registration", registry.open(1L,"5",null,"REGISTRATION_GAPS").route());
        assertEquals("AuthorDiscovery", registry.open(1L,"5",null,"DISCOVERY").route());
        for (String code : List.of("SEAL", "UNKNOWN")) {
            assertThrows(ClientException.class, () -> registry.open(1L, "5", null, code));
        }
        assertThrows(ClientException.class, () -> registry.open(1L, "6", null, "MAIL"));
        var mail = registry.open(1L, "5", null, "MAIL");
        assertEquals(1L, mail.conferenceId());
        assertEquals("MailCompose", mail.route());
    }

    @Test
    void assignmentOnlyGrantsMatchingTaskTools() {
        var task = ConfTaskDO.builder().conferenceId(1L).id(2L).stageCode("CONFERENCE_PREPARATION")
                .taskCode("PROCESS_VISA_INVITATION_LETTERS").taskType("DOCUMENT")
                .principalUserId(6L).principalRole("SECRETARY").taskStatus("IN_PROGRESS").build();
        when(tasks.selectOne(any())).thenReturn(task);
        when(members.hasRole(1L,"6","SECRETARY")).thenReturn(true);
        var enabled = new ToolRegistry(members,tasks,"");
        assertTrue(enabled.available(1L,"6",null).isEmpty());
        assertEquals("ElectronicSeal",enabled.open(1L,"6",2L,"SEAL").route());
        assertThrows(ClientException.class, () -> registry.open(1L,"6",2L,"SEAL"));
        assertThrows(ClientException.class, () -> enabled.open(2L,"6",2L,"SEAL"));
        assertThrows(ClientException.class, () -> enabled.open(1L,"6",2L,"MAIL"));
        task.setPrincipalUserId(7L);
        assertThrows(ClientException.class, () -> enabled.open(1L,"6",2L,"SEAL"));
        task.setPrincipalUserId(6L);
        when(members.hasRole(1L,"6","SECRETARY")).thenReturn(false);
        assertTrue(enabled.available(1L,"6",2L).isEmpty());
    }

    @Test
    void checksPersistedTaskScopeAndState() {
        when(members.isOrganizer(1L, "5")).thenReturn(true);
        assertThrows(ClientException.class, () -> registry.open(1L, "5", 2L, "INVITATION"));
        var task = ConfTaskDO.builder().conferenceId(1L).id(2L).stageCode("CONFERENCE_PREPARATION")
                .taskCode("PROCESS_VISA_INVITATION_LETTERS").taskType("DOCUMENT").taskStatus("IN_PROGRESS").build();
        when(tasks.selectOne(any())).thenReturn(task);
        assertEquals("InvitationGateway", registry.open(1L, "5", 2L, "INVITATION").route());
        assertThrows(ClientException.class, () -> registry.open(1L, "5", 2L, "MAIL"));
        task.setStageCode("REGISTRATION");
        task.setTaskCode("TRACK_AUTHOR_REGISTRATION");
        assertEquals("Registration",registry.open(1L,"5",2L,"REGISTRATION_GAPS").route());
        assertThrows(ClientException.class, () -> registry.open(1L,"5",2L,"DELIVERY"));
        task.setTaskStatus("PENDING_REVIEW");
        assertTrue(registry.available(1L,"5",2L).isEmpty());
        task.setTaskStatus("COMPLETED");
        assertThrows(ClientException.class, () -> registry.open(1L, "5", 2L, "INVITATION"));
    }

    @Test
    void directCallsCannotBypassDisabledTool() {
        com.jxl.ai.intelliconf.common.biz.user.UserContext.setUser(
                com.jxl.ai.intelliconf.common.biz.user.UserInfoDTO.builder().userId("5").username("demo").build());
        try {
            when(members.isOrganizer(1L, "5")).thenReturn(true);
            assertThrows(ClientException.class, () -> registry.requireEnabled(1L, "SEAL"));
            assertDoesNotThrow(() -> registry.requireEnabled(1L, "MAIL"));
        } finally {
            com.jxl.ai.intelliconf.common.biz.user.UserContext.removeUser();
        }
    }

    @Test
    void duplicateCodesRejected() {
        var entry = ToolRegistry.CATALOG.get(0);
        assertThrows(IllegalArgumentException.class, () -> ToolRegistry.validate(List.of(entry, entry)));
    }
}
