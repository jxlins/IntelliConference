package com.jxl.ai.intelliconf.core.data;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static com.jxl.ai.intelliconf.core.data.PaperLedger.*;

class PaperLedgerTest {
    private final Paper paper = new Paper("1", "Demo", "ACCEPTED", List.of("A@example.org", "b@example.org"));

    @Test
    void normalizesWithoutLosingAuthorOrder() {
        var normalized = normalize(paper);
        assertEquals(List.of("a@example.org", "b@example.org"), normalized.authors());
        assertEquals("新增", classify(normalized, Map.of(), Map.of("a@example.org", 1L, "b@example.org", 2L)));
        assertEquals("已存在", classify(normalized, Map.of("1", normalized), Map.of("a@example.org", 1L, "b@example.org", 2L)));
    }

    @Test
    void rejectsAmbiguousMembershipAndChanges() {
        var normalized = normalize(paper);
        assertTrue(classify(normalized, Map.of(), Map.of()).contains("成员"));
        var other = new Paper("1", "Other", "REJECTED", normalized.authors());
        assertTrue(classify(normalized, Map.of("1", other), Map.of("a@example.org", 1L, "b@example.org", 2L)).contains("冲突"));
    }
}
