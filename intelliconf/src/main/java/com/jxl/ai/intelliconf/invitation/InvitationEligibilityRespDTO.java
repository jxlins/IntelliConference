package com.jxl.ai.intelliconf.invitation;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class InvitationEligibilityRespDTO {
    private Boolean eligible;
    private String paperId;
    private String paperTitle;
}
