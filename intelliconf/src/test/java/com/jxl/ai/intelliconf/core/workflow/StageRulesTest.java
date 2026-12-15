package com.jxl.ai.intelliconf.core.workflow;

import com.jxl.ai.intelliconf.dao.entity.ConfTaskDO;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class StageRulesTest {
    @Test
    void parallelWindowsAndCancellation() {
        Date a = new Date(100), b = new Date(200);
        var done = ConfTaskDO.builder().taskStatus("COMPLETED").build();
        var cancelled = ConfTaskDO.builder().taskStatus("CANCELLED").build();
        var open = ConfTaskDO.builder().taskStatus("IN_PROGRESS").build();
        var rows = List.of(done, cancelled, open);
        assertEquals("50.00", StageRules.evaluate(rows,a,b,a).progress().toString());
        assertEquals("PLANNED", StageRules.evaluate(rows,a,b,new Date(99)).status());
        assertEquals("IN_PROGRESS", StageRules.evaluate(rows,a,b,b).status());
        assertEquals("DELAYED", StageRules.evaluate(rows,a,b,new Date(201)).status());
        assertEquals("COMPLETED", StageRules.evaluate(List.of(done,cancelled),a,b,b).status());
        assertEquals("CANCELLED", StageRules.evaluate(List.of(cancelled),a,b,b).status());
        assertEquals(a, StageRules.clamp(new Date(0),a,b));
        assertEquals(b, StageRules.clamp(new Date(300),a,b));
    }
}
