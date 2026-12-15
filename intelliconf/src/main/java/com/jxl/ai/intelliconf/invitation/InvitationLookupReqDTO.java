package com.jxl.ai.intelliconf.invitation;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class InvitationLookupReqDTO {
    @NotBlank(message = "作者名不能为空")
    @Size(max = 100, message = "作者名不能超过100字")
    private String authorName;

    @NotBlank(message = "文章ID不能为空")
    @Size(max = 100, message = "文章ID不能超过100字")
    private String paperId;
}
