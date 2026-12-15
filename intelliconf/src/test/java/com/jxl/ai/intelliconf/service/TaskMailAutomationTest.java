package com.jxl.ai.intelliconf.service;

import com.jxl.ai.intelliconf.core.workflow.TaskGate;
import com.jxl.ai.intelliconf.dao.entity.*;
import com.jxl.ai.intelliconf.dao.mapper.*;
import com.jxl.ai.intelliconf.dto.resp.BasicMailSendRespDTO;
import com.jxl.ai.intelliconf.dto.resp.ContactDTO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import java.util.*;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TaskMailAutomationTest {
    @Mock ConfTaskMapper tasks;
    @Mock ConfTaskMailPlanMapper plans;
    @Mock MemberService members;
    @Mock BasicMailSendService mail;
    @Mock ConferenceTaskService workflow;
    @Mock TaskGate gate;
    @InjectMocks TaskMailAutomationService service;

    @Test void retryOnlyUnsuccessfulAndBlockCancelled() {
        var config = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        var builder = new org.apache.ibatis.builder.MapperBuilderAssistant(config, "test");
        builder.setCurrentNamespace(ConfTaskMailPlanMapper.class.getName());
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(builder, ConfTaskMailPlanDO.class);
        var people = IntStream.range(0,100).mapToObj(i ->
                ContactDTO.builder().email(i+"@example.org").build()).toList();
        var plan = ConfTaskMailPlanDO.builder().id(4L).conferenceId(7L).taskId(3L)
                .successCount(0).status("APPROVED").targetRole("AUTHOR")
                .selectedEmails(String.join("\n", people.stream().map(ContactDTO::getEmail).toList())).build();
        var task = ConfTaskDO.builder().id(3L).conferenceId(7L).taskCode("SEND_FIRST_CFP_EMAIL")
                .taskType("EMAIL").taskStatus("IN_PROGRESS").build();
        when(plans.update(isNull(),any())).thenReturn(1);
        when(plans.selectById(4L)).thenReturn(plan);
        when(tasks.selectById(3L)).thenReturn(task);
        when(members.getParticipantsByRole(7L,"AUTHOR")).thenReturn(people);
        List<String> sent = new ArrayList<>();
        when(mail.sendBatch(eq(7L),isNull(),isNull(),isNull(),anyList(),eq(false))).thenAnswer(call -> {
            List<ContactDTO> recipients = call.getArgument(4);
            var emails = recipients.stream().map(ContactDTO::getEmail).toList();
            var successes = sent.size() >= 100 ? emails : emails.stream().filter(e -> e.equals("0@example.org")).toList();
            sent.addAll(emails);
            return BasicMailSendRespDTO.builder().successEmails(successes).successCount(successes.size())
                    .failCount(emails.size()-successes.size()).build();
        });
        service.sendOne(plan);
        assertEquals("PARTIAL", plan.getStatus());
        assertEquals(99, plan.getFailCount());
        verifyNoInteractions(workflow);
        plan.setStatus("APPROVED");
        service.sendOne(plan);
        assertEquals("SENT", plan.getStatus());
        assertEquals(100, plan.getSuccessCount());
        assertEquals(199, sent.size());
        assertEquals(1, Collections.frequency(sent, "0@example.org"));
        verify(workflow).finishMailTask(7L,3L);
        task.setTaskStatus("CANCELLED");
        service.sendOne(plan);
        assertEquals("CANCELLED", plan.getStatus());
        assertEquals(199, sent.size());
    }
}
