package com.jxl.ai.intelliconf.core.workflow;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.dao.entity.ConfTaskDO;
import com.jxl.ai.intelliconf.dao.entity.ConferenceMailAccountDO;
import com.jxl.ai.intelliconf.dao.mapper.ConfTaskMapper;
import com.jxl.ai.intelliconf.dao.mapper.ConferenceMailAccountMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
@RequiredArgsConstructor
public class TaskGate {
    private final com.jxl.ai.intelliconf.core.data.RegistrationService registrations;
    private final ConfTaskMapper tasks;
    public String coverageIssue(Long id) { return registrations.coverageIssue(id); }
    public boolean usesLedger(Long id) { return registrations.configured(id); }

    private final ConferenceMailAccountMapper accounts;

    // Only hard prerequisites belong here. Stages may overlap.
    private static final Map<String,String> RECORDS = Map.of(
            "PLAN_BUDGET","BUDGET","VENUE_CONTRACT","VENUE","CONFIRM_KEYNOTE_SPEAKERS","GUEST",
            "SPONSOR_AGREEMENT","SPONSOR","IMPORT_EXTERNAL_RESULTS","RESULT","CLOSE_CONFERENCE_PROJECT","DELIVERY");

    private static final Map<String, String> PREVIOUS = Map.ofEntries(
            Map.entry("IMPORT_EXTERNAL_RESULTS","HANDOVER_BATCH"),
            Map.entry("ACK_RESULTS","IMPORT_EXTERNAL_RESULTS"),
            Map.entry("REVIEW_CFP", "DRAFT_CFP"),
            Map.entry("PUBLISH_CFP", "REVIEW_CFP"),
            Map.entry("SEND_FIRST_CFP_EMAIL", "PUBLISH_CFP"),
            Map.entry("ASSIGN_REVIEWERS", "CHECK_CONFLICTS_OF_INTEREST"),
            Map.entry("SEND_REVIEW_INVITATIONS", "ASSIGN_REVIEWERS"),
            Map.entry("RECORD_ACCEPTANCE_DECISIONS", "HOLD_DECISION_MEETING"),
            Map.entry("PREPARE_DECISION_EMAILS", "RECORD_ACCEPTANCE_DECISIONS"),
            Map.entry("SEND_DECISION_NOTICES", "PREPARE_DECISION_EMAILS"),
            Map.entry("FINAL_READINESS_CHECK", "CONDUCT_SYSTEM_REHEARSAL"));

    public static String prerequisite(String taskCode) {
        return PREVIOUS.get(taskCode);
    }

    public static boolean sendsMail(ConfTaskDO task) {
        return "EMAIL".equals(task.getTaskType()) && !"PREPARE_DECISION_EMAILS".equals(task.getTaskCode());
    }

    public static boolean needsReview(ConfTaskDO task) {
        return Integer.valueOf(1).equals(task.getNeedReview()) && !sendsMail(task)
                && !("SYSTEM_CHECK".equals(task.getCompletionType()) && EvidenceCheck.supports(task.getTaskCode()));
    }

    public void check(ConfTaskDO task, Date now) {
        if (task.getId() != null && tasks.openWork(task.getConferenceId(),task.getId()) > 0) {
            throw new ClientException("请先完成或取消所有协作子任务");
        }
        if (task.getPlannedStartTime() != null && now.before(task.getPlannedStartTime())) {
            throw new ClientException("尚未到计划开始时间");
        }
        if (task.getId() != null && tasks.outstandingDependencies(task.getConferenceId(), task.getId()) > 0) {
            throw new ClientException("仍有必需前置任务未完成，或等待期尚未结束");
        }
        if ("TRACK_AUTHOR_REGISTRATION".equals(task.getTaskCode()) && usesLedger(task.getConferenceId())) {
            String issue=coverageIssue(task.getConferenceId());
            if (issue!=null) throw new ClientException(issue);
        }
        if (Set.of("PUBLISH_FINAL_PROGRAM","ACTUAL_PRESENTATIONS","CHECK_PROGRAM_CONFLICTS",
                "PUBLISH_PROCEEDINGS","ISSUE_CERTIFICATES").contains(task.getTaskCode())) {
            boolean actual = !Set.of("PUBLISH_FINAL_PROGRAM","CHECK_PROGRAM_CONFLICTS").contains(task.getTaskCode());
            if (tasks.incompleteProgram(task.getConferenceId(),actual)>0)
                throw new ClientException(actual ? "请先在议程中确认每场报告结果" : "请先安排有效场次");
        }
        String kind = RECORDS.get(task.getTaskCode());
        if (kind != null && tasks.unresolvedRecords(task.getConferenceId(),kind)>0) {
            throw new ClientException("请先由组织者在会务台账确认对应记录，且不得有待办项");
        }
        String previous = prerequisite(task.getTaskCode());
        if (previous != null) {
            var before = tasks.selectOne(Wrappers.lambdaQuery(ConfTaskDO.class)
                    .eq(ConfTaskDO::getConferenceId, task.getConferenceId()).eq(ConfTaskDO::getTaskCode, previous));
            if (before == null || !"COMPLETED".equals(before.getTaskStatus())) {
                throw new ClientException("请先完成前置任务：" + (before == null ? previous : before.getTaskName()));
            }
        }
        if ("CONFIGURE_MAIL_ACCOUNT".equals(task.getTaskCode()) || sendsMail(task)) {
            var account = accounts.selectOne(Wrappers.lambdaQuery(ConferenceMailAccountDO.class)
                    .eq(ConferenceMailAccountDO::getConferenceId, task.getConferenceId()));
            if (account == null || !Boolean.TRUE.equals(account.getEnabled())
                    || !"SUCCESS".equals(account.getLastTestStatus())) {
                throw new ClientException("请先启用会议邮箱并通过连接测试");
            }
        }
    }

    public static void checkReview(ConfTaskDO task, Long actor, boolean authorized, String reason) {
        if (!"PENDING_REVIEW".equals(task.getTaskStatus()) || !needsReview(task)) {
            throw new ClientException("任务不在待审核状态，请刷新");
        }
        if (!authorized || actor == null || actor.equals(task.getCompletedBy())) {
            throw new ClientException("需由提交人以外的会议组织者或大会主席审核");
        }
        if (reason == null || reason.isBlank()) throw new ClientException("请填写审核意见");
    }
}
