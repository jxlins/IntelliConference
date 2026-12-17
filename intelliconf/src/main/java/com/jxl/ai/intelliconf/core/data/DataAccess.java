package com.jxl.ai.intelliconf.core.data;

import java.util.Set;

/** Resolve from active membership on each request. Never accept these flags from a client. */
public record DataAccess(boolean owner, boolean paperRead, boolean paperWrite,
                         boolean programRead, boolean programWrite, Set<String> operations) {
    public static DataAccess forRoles(Set<String> roles) {
        boolean owner = roles.contains("ORGANIZER");
        boolean secretary = roles.contains("SECRETARY");
        boolean editor = owner || secretary || roles.contains("PROGRAM_CHAIR");
        boolean reader = editor || roles.contains("PUBLICATION_CHAIR") || roles.contains("GENERAL_CHAIR");
        Set<String> operations = owner ? Set.of("BUDGET","EXPENSE","VENUE","GUEST","SPONSOR","DELIVERY","RESULT")
                : secretary ? Set.of("VENUE","GUEST","DELIVERY","RESULT")
                : roles.contains("LOCAL_CHAIR") ? Set.of("VENUE","GUEST") : Set.of();
        return new DataAccess(owner, reader, editor, reader || roles.contains("LOCAL_CHAIR"), editor, operations);
    }
}
