package com.jxl.ai.intelliconf.service;

import java.util.Set;

public interface ConferenceMemberRoleService {
    Set<String> getRoleCodes(Long conferenceId, String userId);
    boolean canManageStaff(Long conferenceId, String userId);
    void requireStaffManager(Long conferenceId, String userId);
    boolean isConferenceMember(Long conferenceId, String userId);
    boolean hasRole(Long conferenceId, String userId, String roleCode);
    boolean isOrganizer(Long conferenceId, String userId);
    void requireMember(Long conferenceId, String userId);
    void requireOrganizer(Long conferenceId, String userId);
    default boolean currentLead(Long conferenceId,String actor,Long lead,String role) {
        return lead!=null && lead.toString().equals(actor)
                && (role==null || role.isBlank() || hasRole(conferenceId,actor,role));
    }
}
