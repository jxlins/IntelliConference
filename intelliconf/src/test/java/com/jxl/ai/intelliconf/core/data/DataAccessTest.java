package com.jxl.ai.intelliconf.core.data;

import org.junit.jupiter.api.Test;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DataAccessTest {
    @Test void rolesCombineWithoutGrantingOwnerPrivileges() {
        var access = DataAccess.forRoles(Set.of("LOCAL_CHAIR", "PUBLICATION_CHAIR"));
        assertEquals(Set.of("VENUE", "GUEST", "PUBLICATION"), access.operations());
        assertEquals(Set.of("FINANCE_CLOSE"), DataAccess.forRoles(Set.of("FINANCE_OFFICER")).operations());
        assertTrue(access.paperRead());
        assertFalse(access.paperWrite());
        assertTrue(access.programRead());
        assertFalse(access.programWrite());
        assertFalse(access.owner());
    }

    @Test void unknownAndInactiveRolesGrantNothing() {
        assertEquals(DataAccess.forRoles(Set.of()), DataAccess.forRoles(Set.of("UNKNOWN")));
        assertFalse(DataAccess.forRoles(Set.of()).programRead());
        assertFalse(DataAccess.forRoles(Set.of()).paperRead());
        assertTrue(DataAccess.forRoles(Set.of()).operations().isEmpty());
    }

    @Test void managementAndProgramHaveDifferentScopes() {
        var secretary = DataAccess.forRoles(Set.of("SECRETARY"));
        assertTrue(secretary.paperWrite() && secretary.programWrite());
        assertTrue(secretary.operations().contains("DELIVERY"));
        assertFalse(secretary.operations().contains("BUDGET"));
        var program = DataAccess.forRoles(Set.of("PROGRAM_CHAIR"));
        assertTrue(program.paperWrite() && program.programWrite());
        assertTrue(program.operations().isEmpty());
        assertTrue(DataAccess.forRoles(Set.of("ORGANIZER")).operations().contains("BUDGET"));
    }
}
