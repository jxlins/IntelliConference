package com.jxl.ai.intelliconf.core.workflow;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TaskInboxTest {
    @Test void deadlineWindowIncludesExactDeadlineAnd24Hours() {
        assertNull(TaskInbox.deadline(0,86400001));
        assertEquals("DUE",TaskInbox.deadline(0,86400000));
        assertEquals("DUE",TaskInbox.deadline(0,0));
        assertEquals("OVERDUE",TaskInbox.deadline(1,0));
    }
}
