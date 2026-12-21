package com.jxl.ai.intelliconf.tools;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ToolExecutionTest {
    @Test
    void fingerprintPreservesInputBoundaries() {
        assertNotEquals(ToolExecution.digest("ab", "c"), ToolExecution.digest("a", "bc"));
        assertEquals(64, ToolExecution.digest("example").length());
        assertEquals(ToolExecution.digest("a"), ToolExecution.digest("a"));
    }

    @Test
    void preservesLongTaskIdsAndRejectsOverflow() {
        var request=new org.springframework.mock.web.MockHttpServletRequest();
        request.addHeader("X-Task-Id","2134971559996035074");
        assertEquals(2134971559996035074L,ToolExecution.taskId(request));
        request.removeHeader("X-Task-Id");
        request.addHeader("X-Task-Id","9223372036854775808");
        assertThrows(ClientException.class,()->ToolExecution.taskId(request));
    }

    @Test
    void requestKeysCannotContainUserText() {
        assertThrows(ClientException.class, () -> ToolExecution.key("a@example.org"));
        assertEquals("1234567890123456", ToolExecution.key("1234567890123456"));
    }
}
