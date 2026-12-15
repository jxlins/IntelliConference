package com.jxl.ai.intelliconf.invitation;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class InvitationConfigRespDTO {
    private Long conferenceId;
    private Long generatorConferenceId;
    private Boolean enabled;
    private String publicApiKey;
    private String adminUrl;
    private String publicApiBaseUrl;
    private String eligibilityPath;
    private String pdfPath;
}
