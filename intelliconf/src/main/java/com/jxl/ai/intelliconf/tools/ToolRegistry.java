package com.jxl.ai.intelliconf.tools;

import com.jxl.ai.intelliconf.common.biz.user.UserContext;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.dao.entity.ConfTaskDO;
import com.jxl.ai.intelliconf.dao.mapper.ConfTaskMapper;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class ToolRegistry {
    private static final Set<String> ASSIGNED = Set.of("DISCOVERY","MAIL","SEAL","INVITATION");

    public record Tool(String code, String name, String route, Set<String> stages, Set<String> types,
                       Set<String> taskCodes, String input, String output) {
        public String getPermission() { return ASSIGNED.contains(code) ? "ORGANIZER_OR_ASSIGNEE" : "ORGANIZER"; }
        public String getMode() { return "ASSISTED"; }

        boolean matches(ConfTaskDO task) {
            return task.getStageCode() != null && stages.contains(task.getStageCode())
                    && ((task.getTaskType() != null && types.contains(task.getTaskType()))
                    || (task.getTaskCode() != null && taskCodes.contains(task.getTaskCode())));
        }
    }

    public record Launch(String code, String route, Long conferenceId, Long taskId) {}

    static final List<Tool> CATALOG = List.of(
            new Tool("DISCOVERY", "潜在作者发现", "AuthorDiscovery",
                    Set.of("CONFERENCE_STARTUP","CALL_FOR_PAPERS"), Set.of(),
                    Set.of("IMPORT_POTENTIAL_AUTHOR_LIST","UPDATE_POTENTIAL_AUTHORS","DEFINE_CFP_TOPICS"),
                    "会议主题和检索范围","待人工核对的作者候选"),
            new Tool("REGISTRATION_GAPS", "注册缺口核对", "Registration",
                    Set.of("REGISTRATION"), Set.of(),
                    Set.of("TRACK_AUTHOR_REGISTRATION","SEND_REGISTRATION_REMINDERS","GENERATE_REGISTRATION_REPORT"),
                    "录用稿与报名记录","仍缺有效注册的论文及联系方式"),
            new Tool("DELIVERY", "证书与出版核对", "Program",
                    Set.of("CONFERENCE_DAYS","POST_CONFERENCE"), Set.of(),
                    Set.of("ACTUAL_PRESENTATIONS","ISSUE_CERTIFICATES","PUBLISH_PROCEEDINGS","ARCHIVE_CONFERENCE_MATERIALS"),
                    "签到和主持人确认记录","参会与报告候选、出版例外清单"),
            new Tool("INVITATION", "邀请函与资格核对", "InvitationGateway",
                    Set.of("CONFERENCE_PREPARATION", "REGISTRATION"), Set.of(),
                    Set.of("PROCESS_VISA_INVITATION_LETTERS"), "作者和文章编号", "资格查询，创建者可配置官网接口"),
            new Tool("SEAL", "电子印章", "ElectronicSeal",
                    Set.of("REGISTRATION", "CONFERENCE_PREPARATION", "POST_CONFERENCE"),
                    Set.of("DOCUMENT"), Set.of("ISSUE_CERTIFICATES"), "PDF、印章和位置", "盖章 PDF"),
            new Tool("MAIL", "撰写邮件", "MailCompose",
                    Set.of("CONFERENCE_STARTUP", "CALL_FOR_PAPERS", "REVIEW", "REGISTRATION",
                            "CONFERENCE_PREPARATION", "CONFERENCE_DAYS", "POST_CONFERENCE"),
                    Set.of("EMAIL"), Set.of(), "收件人、主题和正文", "发送结果"));

    private final ConferenceMemberRoleService members;
    private final ConfTaskMapper tasks;
    private final Set<String> disabled;

    public ToolRegistry(ConferenceMemberRoleService members, ConfTaskMapper tasks,
                        @Value("${INTELLICONF_DISABLED_TOOLS:}") String disabled) {
        validate(CATALOG);
        this.members = members;
        this.tasks = tasks;
        this.disabled = Arrays.stream(disabled.split(",")).map(String::trim).collect(Collectors.toUnmodifiableSet());
    }

    static void validate(List<Tool> tools) {
        if (tools.stream().map(Tool::code).distinct().count() != tools.size()) {
            throw new IllegalArgumentException("Duplicate tool code");
        }
    }

    public List<Tool> available(Long conferenceId, String actor, Long taskId) {
        members.requireMember(conferenceId, actor);
        boolean owner = members.isOrganizer(conferenceId, actor);
        if ((!owner && taskId == null) || tasks.toolConferenceOpen(conferenceId) != 1) return List.of();
        var enabled = CATALOG.stream().filter(tool -> !disabled.contains(tool.code()));
        if (taskId == null) return enabled.toList();
        ConfTaskDO task = tasks.selectOne(Wrappers.lambdaQuery(ConfTaskDO.class)
                .eq(ConfTaskDO::getConferenceId, conferenceId).eq(ConfTaskDO::getId, taskId));
        if (task == null || !conferenceId.equals(task.getConferenceId()) || !taskId.equals(task.getId())) {
            throw new ClientException("会议任务不存在");
        }
        if (task.getTaskStatus() == null || !Set.of("NOT_STARTED","IN_PROGRESS","REJECTED").contains(task.getTaskStatus())) return List.of();
        if (!owner) {
            if (task.getPrincipalUserId() == null || !task.getPrincipalUserId().toString().equals(actor)
                    || (task.getPrincipalRole() != null && !task.getPrincipalRole().isBlank()
                        && !members.hasRole(conferenceId,actor,task.getPrincipalRole()))) return List.of();
            enabled = enabled.filter(tool -> ASSIGNED.contains(tool.code()));
        }
        return enabled.filter(tool -> tool.matches(task)).toList();
    }

    public boolean owner(Long conferenceId) {
        return members.isOrganizer(conferenceId, UserContext.getUserId());
    }

    public void requireEnabled(Long conferenceId, String code) {
        open(conferenceId, UserContext.getUserId(), null, code);
    }

    public Launch open(Long conferenceId, String actor, Long taskId, String code) {
        Tool tool = available(conferenceId, actor, taskId).stream().filter(t -> t.code().equals(code))
                .findFirst().orElseThrow(() -> new ClientException("该工具不可用或无权访问"));
        return new Launch(code, tool.route(), conferenceId, taskId);
    }
}
