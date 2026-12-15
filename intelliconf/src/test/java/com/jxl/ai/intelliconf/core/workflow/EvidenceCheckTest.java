package com.jxl.ai.intelliconf.core.workflow;

import com.jxl.ai.intelliconf.dao.entity.ConfTaskDO;
import com.jxl.ai.intelliconf.dao.entity.ConfTaskAttachmentDO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class EvidenceCheckTest {
    @ParameterizedTest
    @ValueSource(strings = {"CHECK_CONFLICTS_OF_INTEREST", "RECORD_ACCEPTANCE_DECISIONS",
            "TRACK_AUTHOR_REGISTRATION", "CONDUCT_SYSTEM_REHEARSAL", "FINAL_READINESS_CHECK",
            "CLOSE_CONFERENCE_PROJECT"})
    void requiresScopedEvidenceAndIndependentReview(String code) {
        var task = ConfTaskDO.builder().taskCode(code).conferenceId(1L).id(2L).needReview(1).build();
        var file = ConfTaskAttachmentDO.builder().conferenceId(1L).taskId(2L).fileSize(10L).uploadedBy(3L).build();
        assertFalse(EvidenceCheck.evaluate(task, null, 4L, true, 0).getCanComplete());
        assertFalse(EvidenceCheck.evaluate(task, file, 3L, true, 0).getCanComplete());
        assertFalse(EvidenceCheck.evaluate(task, file, 4L, false, 0).getCanComplete());
        assertTrue(EvidenceCheck.evaluate(task, file, 4L, true, 0).getCanComplete());
        if (code.equals("CLOSE_CONFERENCE_PROJECT")) {
            assertFalse(EvidenceCheck.evaluate(task, file, 4L, true, 2).getCanComplete());
        }
        task.setNeedReview(0);
        assertTrue(EvidenceCheck.evaluate(task, file, 3L, false, 0).getCanComplete());
        file.setConferenceId(5L);
        assertFalse(EvidenceCheck.evaluate(task, file, 4L, true, 0).getCanComplete());
    }

    @Test
    void unknownChecksFailClosed() {
        var task = ConfTaskDO.builder().taskCode("UNKNOWN").build();
        assertFalse(EvidenceCheck.evaluate(task, null, 4L, true, 0).getCanComplete());
    }
}
