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
        var operations = new java.util.HashSet<String>();
        if (owner) operations.addAll(Set.of("BUDGET","EXPENSE","SPONSOR"));
        if (owner || secretary || roles.contains("LOCAL_CHAIR")) operations.addAll(Set.of("VENUE","GUEST"));
        if (owner || secretary) operations.addAll(Set.of("DELIVERY","RESULT","CERTIFICATE","FIELD_REVIEW"));
        if (owner || roles.contains("PUBLICATION_CHAIR")) operations.add("PUBLICATION");
        if (owner || roles.contains("FINANCE_OFFICER")) operations.add("FINANCE_CLOSE");
        return new DataAccess(owner, reader, editor, reader || roles.contains("LOCAL_CHAIR"), editor, Set.copyOf(operations));
    }
}
