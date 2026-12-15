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
    void requestKeysCannotContainUserText() {
        assertThrows(ClientException.class, () -> ToolExecution.key("a@example.org"));
        assertEquals("1234567890123456", ToolExecution.key("1234567890123456"));
    }
}
