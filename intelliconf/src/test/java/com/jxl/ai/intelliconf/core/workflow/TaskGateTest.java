package com.jxl.ai.intelliconf.core.workflow;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.dao.entity.ConfTaskDO;
import com.jxl.ai.intelliconf.dao.mapper.ConfTaskMapper;
import org.junit.jupiter.api.Test;
import java.util.Date;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TaskGateTest {
    @Test void reviewIsIndependentAndCannotBeReplayed() {
        var task = ConfTaskDO.builder().taskCode("DRAFT_CFP").needReview(1).completedBy(4L)
                .taskStatus("PENDING_REVIEW").build();
        assertThrows(ClientException.class, () -> TaskGate.checkReview(task,4L,true,"OK"));
        assertThrows(ClientException.class, () -> TaskGate.checkReview(task,5L,false,"OK"));
        assertThrows(ClientException.class, () -> TaskGate.checkReview(task,5L,true," "));
        TaskGate.checkReview(task,5L,true,"OK");
        task.setTaskStatus("COMPLETED");
        assertThrows(ClientException.class, () -> TaskGate.checkReview(task,5L,true,"OK"));
    }

    @Test void respectsPrerequisitesAndTime() {
        var mapper = mock(ConfTaskMapper.class);
        var gate = new TaskGate(null,mapper,null,null,mock(com.jxl.ai.intelliconf.core.data.DeliveryReview.class));
        var task = ConfTaskDO.builder().conferenceId(7L).taskCode("PUBLISH_CFP").plannedStartTime(new Date(20)).build();
        assertThrows(ClientException.class, () -> gate.check(task, new Date(19)));
        verifyNoInteractions(mapper);
        assertThrows(ClientException.class, () -> gate.check(task,new Date(20)));
        when(mapper.selectOne(any())).thenReturn(ConfTaskDO.builder().taskStatus("COMPLETED").build());
        gate.check(task,new Date(20));
    }
}
