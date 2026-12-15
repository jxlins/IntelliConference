package com.jxl.ai.intelliconf.invitation;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.jxl.ai.intelliconf.common.database.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("conference_invitation_config")
public class ConferenceInvitationConfigDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long conferenceId;
    private Long generatorConferenceId;
    private Integer enabled;
    private String publicApiKey;
}
