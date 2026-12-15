package com.jxl.ai.intelliconf.dto.req;

import lombok.Data;

@Data
public class TaskCompleteReqDTO {

    private String completionDesc;

    private String completionUrl;

    private Long evidenceId;
}
