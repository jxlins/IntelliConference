package com.jxl.ai.intelliconf.service.impl;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.TypeReference;
import com.jxl.ai.intelliconf.core.workflow.EvidenceCheck;
import com.jxl.ai.intelliconf.core.workflow.StageRules;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.jxl.ai.intelliconf.common.constant.ConferenceSetupConstant;
import com.jxl.ai.intelliconf.common.constant.ConferenceTaskConstant;
import com.jxl.ai.intelliconf.common.constant.RedisCacheConstant;
import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.dao.entity.ConfCommitteeRoleDefDO;
import com.jxl.ai.intelliconf.dao.entity.ConfCommitteeDO;
import com.jxl.ai.intelliconf.dao.entity.ConfMemberRoleDO;
import com.jxl.ai.intelliconf.dao.entity.ConfStageDO;
import com.jxl.ai.intelliconf.dao.entity.ConfStageDefDO;
import com.jxl.ai.intelliconf.dao.entity.ConfTaskAttachmentDO;
import com.jxl.ai.intelliconf.dao.entity.ConfTaskDO;
import com.jxl.ai.intelliconf.dao.entity.ConfTaskActionLogDO;
import com.jxl.ai.intelliconf.dao.entity.ConfTaskAssignmentDO;
import com.jxl.ai.intelliconf.dao.entity.ConfTaskDefDO;
import com.jxl.ai.intelliconf.dao.entity.ConfTaskInstanceDO;
import com.jxl.ai.intelliconf.dao.entity.ConfTaskLogDO;
import com.jxl.ai.intelliconf.dao.entity.ConferenceDO;
import com.jxl.ai.intelliconf.dao.mapper.ConfCommitteeMapper;
import com.jxl.ai.intelliconf.dao.mapper.ConfCommitteeRoleDefMapper;
import com.jxl.ai.intelliconf.dao.mapper.ConfMemberRoleMapper;
import com.jxl.ai.intelliconf.dao.mapper.ConfStageDefMapper;
import com.jxl.ai.intelliconf.dao.mapper.ConfStageMapper;
import com.jxl.ai.intelliconf.dao.mapper.ConfTaskAttachmentMapper;
import com.jxl.ai.intelliconf.dao.mapper.ConfTaskActionLogMapper;
import com.jxl.ai.intelliconf.dao.mapper.ConfTaskAssignmentMapper;
import com.jxl.ai.intelliconf.dao.mapper.ConfTaskDefMapper;
import com.jxl.ai.intelliconf.dao.mapper.ConfTaskLogMapper;
import com.jxl.ai.intelliconf.dao.mapper.ConfTaskMapper;
import com.jxl.ai.intelliconf.dao.mapper.ConfTaskInstanceMapper;
import com.jxl.ai.intelliconf.dao.mapper.ConferenceMapper;
import com.jxl.ai.intelliconf.dto.req.ConferenceTaskQueryReqDTO;
import com.jxl.ai.intelliconf.dto.req.TaskAssignReqDTO;
import com.jxl.ai.intelliconf.dto.req.TaskCompleteReqDTO;
import com.jxl.ai.intelliconf.dto.req.TaskActionReqDTO;
import com.jxl.ai.intelliconf.dto.resp.ConferenceTaskRespDTO;
import com.jxl.ai.intelliconf.dto.resp.TaskAssigneeCandidateRespDTO;
import com.jxl.ai.intelliconf.dto.resp.TaskCompleteRespDTO;
import com.jxl.ai.intelliconf.dto.resp.TaskActionLogRespDTO;
import com.jxl.ai.intelliconf.dto.resp.TaskSystemCheckRespDTO;
import com.jxl.ai.intelliconf.core.workflow.OrganizerPlan;
import com.jxl.ai.intelliconf.enums.ConferenceRole;
import com.jxl.ai.intelliconf.service.ConferencePermissionService;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import com.jxl.ai.intelliconf.service.ConferenceTaskService;
import com.jxl.ai.intelliconf.service.ConferenceTaskVisibilityService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.math.BigDecimal;
import com.jxl.ai.intelliconf.core.workflow.TaskGate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ConferenceTaskServiceImpl implements ConferenceTaskService {

    private static final long TASK_CACHE_TTL_MINUTES = 30L;

    private final TaskGate taskGate;
    private final com.jxl.ai.intelliconf.dao.mapper.ConfTaskMailPlanMapper mailPlans;
    private final ConfTaskInstanceMapper taskMapper;
    private final ConfTaskMapper conferenceTaskMapper;
    private final ConfTaskDefMapper taskDefMapper;
    private final ConfStageMapper stageMapper;
    private final ConfStageDefMapper stageDefMapper;
    private final ConferenceMapper conferenceMapper;
    private final ConfTaskAssignmentMapper assignmentMapper;
    private final ConfTaskActionLogMapper actionLogMapper;
    private final ConfTaskAttachmentMapper taskAttachmentMapper;
    private final ConfTaskLogMapper taskLogMapper;
    private final ConfCommitteeMapper committeeMapper;
    private final ConfCommitteeRoleDefMapper committeeRoleDefMapper;
    private final ConfMemberRoleMapper memberRoleMapper;
    private final ConferenceTaskVisibilityService visibilityService;
    private final ConferenceMemberRoleService memberRoleService;
    private final ConferencePermissionService conferencePermissionService;
    private final StringRedisTemplate stringRedisTemplate;
    private final com.jxl.ai.intelliconf.core.workflow.ReviewFlow reviews;

    @Override
    public List<ConferenceTaskRespDTO> previewTasksForConference(Long conferenceId, String currentUserId) {
        ConferenceDO conference = requireConferenceForGeneratedTasks(conferenceId);
        List<ConfStageDO> stages = loadConferenceStages(conferenceId);
        List<ConfStageDefDO> stageDefs = loadEnabledStageDefs();
        List<ConfTaskDefDO> taskDefs = loadEnabledTaskDefs(stageDefs);
        if (conferenceMapper.hasProfile(conferenceId) > 0) return listGeneratedTasksByConference(conferenceId, stages);
        log.info("Preview conference tasks generated, conferenceId={}, taskTemplateCount={}", conferenceId, taskDefs.size());
        return buildTaskPreview(conference, stages, stageDefs, taskDefs);
    }

    @Override
    @Transactional
    public List<ConferenceTaskRespDTO> generateTasksForConference(Long conferenceId, String currentUserId) {
        log.info("Start generating conference tasks, conferenceId={}", conferenceId);
        ConferenceDO conference = requireConferenceForGeneratedTasks(conferenceId);
        List<ConfStageDO> stages = loadConferenceStages(conferenceId);
        List<ConfStageDefDO> stageDefs = loadEnabledStageDefs();
        List<ConfTaskDefDO> taskDefs = loadEnabledTaskDefs(stageDefs);
        if (conferenceMapper.hasProfile(conferenceId) > 0) throw new ClientException("请通过会议方案重新规划");
        log.info("Loaded task templates for generation, conferenceId={}, count={}", conferenceId, taskDefs.size());

        Map<String, ConfStageDO> stageMap = buildStageMap(stages);
        Map<Long, ConfStageDefDO> stageDefMap = stageDefs.stream()
                .collect(Collectors.toMap(ConfStageDefDO::getId, item -> item, (left, right) -> left));
        int insertedCount = 0;
        int updatedCount = 0;
        Long operatorId = parseLongSafely(currentUserId);
        Date now = new Date();
        for (ConfTaskDefDO taskDef : taskDefs) {
            ConfStageDefDO stageDef = stageDefMap.get(taskDef.getStageDefId());
            if (stageDef == null) {
                throw new ClientException("Task template cannot match enabled stage template, taskCode=" + taskDef.getTaskCode());
            }
            ConfStageDO stage = stageMap.get(stageDef.getStageCode());
            if (stage == null) {
                throw new ClientException("Conference stage instance missing for stageCode=" + stageDef.getStageCode());
            }
            Date[] plannedTime = calculateTaskPlannedTime(conference, stage, taskDef);
            if (insertOrUpdateTask(conferenceId, stage, taskDef, plannedTime, operatorId, now)) {
                insertedCount++;
            } else {
                updatedCount++;
            }
        }

        ConferenceDO updateConference = new ConferenceDO();
        updateConference.setSetupStatus(ConferenceSetupConstant.TASK_GENERATED);
        conferenceMapper.update(updateConference, Wrappers.lambdaUpdate(ConferenceDO.class)
                .eq(ConferenceDO::getId, conferenceId));

        for (ConfStageDO stage : stages) {
            recalculateStageProgress(conferenceId, stage.getId(), operatorId, now);
        }
        List<ConferenceTaskRespDTO> result = listGeneratedTasksByConference(conferenceId, stages);
        evictGeneratedTaskCacheAfterCommit(conferenceId);
        log.info("Conference task generation completed, conferenceId={}, inserted={}, updated={}, returned={}",
                conferenceId, insertedCount, updatedCount, result.size());
        return result;
    }

    @Override
    public List<ConferenceTaskRespDTO> listGeneratedTasksForConference(Long conferenceId, String currentUserId) {
        var conference = requireConferenceTaskViewPermission(conferenceId, currentUserId);
        boolean owner = memberRoleService.isOrganizer(conferenceId, currentUserId);
        var rows = owner ? getGeneratedTasksFromCache(conferenceId) : null;
        if (rows == null) {
            rows = listGeneratedTasksByConference(conferenceId, loadConferenceStages(conferenceId));
            if (owner) putGeneratedTasksToCache(conferenceId, rows);
        }
        // Only the meeting-wide snapshot goes into Redis. Compute personal flags after reading it.
        var designated = reviews.assignments(conferenceId);
        var visible = filterGeneratedTasksByVisibility(conferenceId, currentUserId, rows,designated);
        Long actor = parseLongSafely(currentUserId);
        if (actor == null || "ARCHIVED".equals(conference.getCurrentState())) return visible;
        boolean reviewer = isReviewer(conferenceId, currentUserId);
        var blocked = conferenceTaskMapper.blockedTaskIds(conferenceId);
        var completed = rows.stream().filter(row -> "COMPLETED".equals(row.getTaskStatus()))
                .map(ConferenceTaskRespDTO::getTaskCode).collect(Collectors.toSet());
        boolean awaitingResults = rows.stream().anyMatch(row -> "ACK_RESULTS".equals(row.getTaskCode())
                && !Set.of("COMPLETED","CANCELLED").contains(row.getTaskStatus()));
        for (var row : visible) {
            boolean assigned = actor.equals(row.getPrincipalUserId());
            if ("PENDING_REVIEW".equals(row.getTaskStatus())) {
                boolean submitted = actor.equals(row.getCompletedBy());
                if (matchesReviewer(designated.get(row.getTaskId()),actor,reviewer) && !submitted && Boolean.TRUE.equals(row.getRequiresSubmission())) {
                    row.setPersonalState("REVIEW");
                } else if (assigned || submitted) {
                    row.setPersonalState("WAIT_REVIEW");
                }
            } else if (assigned && assignableStatus(row.getTaskStatus())) {
                String previous = TaskGate.prerequisite(row.getTaskCode());
                boolean waiting = blocked.contains(row.getTaskId()) || (previous != null && !completed.contains(previous))
                        || (awaitingResults && "TRACK_AUTHOR_REGISTRATION".equals(row.getTaskCode()));
                row.setPersonalState(waiting ? "WAIT_DEPENDENCY" : "ASSIGNED");
            }
        }
        return visible;
    }

    @Override
    public void evictGeneratedTaskCacheAfterCommit(Long conferenceId) {
        Runnable evict = () -> evictGeneratedTaskCache(conferenceId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evict.run();
                }
            });
            return;
        }
        evict.run();
    }

    @Override
    public List<ConferenceTaskRespDTO> listMyTasks(Long conferenceId, String currentUserId, ConferenceTaskQueryReqDTO query) {
        return visibilityService.listMyTasks(conferenceId, currentUserId, query).stream().map(this::toResp).toList();
    }

    @Override
    public List<ConferenceTaskRespDTO> listAllTasksForOrganizer(Long conferenceId, String currentUserId, ConferenceTaskQueryReqDTO query) {
        return visibilityService.listAllTasksForOrganizer(conferenceId, currentUserId, query).stream().map(this::toResp).toList();
    }

    @Override
    @Transactional(readOnly=true)
    public ConferenceTaskRespDTO getTaskDetail(Long conferenceId, Long taskInstanceId, String currentUserId) {
        ConfTaskDO generatedTask = conferenceTaskMapper.selectOne(Wrappers.lambdaQuery(ConfTaskDO.class)
                .eq(ConfTaskDO::getId, taskInstanceId)
                .eq(ConfTaskDO::getConferenceId, conferenceId)
                .last("limit 1"));
        if (generatedTask != null) {
            requireConferenceTaskViewPermission(conferenceId, currentUserId);
            validateGeneratedTaskViewPermission(conferenceId, generatedTask, currentUserId);
            var detail = toGeneratedTaskResp(generatedTask);
            String code = generatedTask.getTaskCode();
            if (OrganizerPlan.MATERIALS.containsKey(code) && taskGate.usesLedger(conferenceId)) {
                detail.setCompletionType("SYSTEM_CHECK");
                detail.setTaskDesc(OrganizerPlan.instructions(code,detail.getTaskDesc()));
            }
            if (OrganizerPlan.RESULT_FLOW.contains(code) && taskGate.usesLedger(conferenceId)) {
                String guidance = OrganizerPlan.instructions(code,detail.getTaskDesc());
                int next = OrganizerPlan.RESULT_FLOW.indexOf(code) + 1;
                if (next < OrganizerPlan.RESULT_FLOW.size()) {
                    var target = conferenceTaskMapper.selectOne(Wrappers.lambdaQuery(ConfTaskDO.class)
                            .eq(ConfTaskDO::getConferenceId,conferenceId)
                            .eq(ConfTaskDO::getTaskCode,OrganizerPlan.RESULT_FLOW.get(next)));
                    String lead = "待指派，请联系组织者";
                    if (target != null && target.getPrincipalUserId()!=null
                            && eligibleAssignees(target,null).stream()
                            .anyMatch(m -> target.getPrincipalUserId().equals(m.getUserId()))) {
                        lead = StringUtils.hasText(target.getPrincipalName()) ? target.getPrincipalName() : "已指派";
                    }
                    guidance += "\n下一步负责人：" + lead;
                }
                detail.setTaskDesc(guidance);
            }
            detail.setCanProvideEvidence(EvidenceCheck.chairCheck(generatedTask)
                    && memberRoleService.canManageStaff(conferenceId,currentUserId));
            detail.setReviewVersion(reviews.revision(conferenceId,taskInstanceId));
            detail.setCanReview("PENDING_REVIEW".equals(generatedTask.getTaskStatus())
                    && !java.util.Objects.equals(generatedTask.getCompletedBy(), parseLongSafely(currentUserId))
                    && mayReview(conferenceId,taskInstanceId,currentUserId));
            return detail;
        }
        return toResp(requireVisibleTask(conferenceId, taskInstanceId, currentUserId));
    }

    @Override
    public TaskSystemCheckRespDTO getTaskSystemCheck(Long conferenceId, Long taskId, String currentUserId) {
        requireConferenceTaskViewPermission(conferenceId, currentUserId);
        ConfTaskDO task = requireGeneratedTask(conferenceId, taskId);
        validateGeneratedTaskViewPermission(conferenceId, task, currentUserId);
        if (!ConferenceTaskConstant.COMPLETION_TYPE_SYSTEM_CHECK.equals(resolveCompletionType(task))) {
            throw new ClientException("This task does not support system check");
        }
        return buildSystemCheckResp(task, currentUserId);
    }

    @Override
    public List<TaskAssigneeCandidateRespDTO> listTaskAssigneeCandidates(Long conferenceId, Long taskId, String currentUserId) {
        ConfTaskDO task = requireGeneratedTask(conferenceId, taskId);
        requireAssignmentAccess(conferenceId,currentUserId,task);
        if (!assignable(task)) return List.of();
        var counts = conferenceTaskMapper.selectList(Wrappers.lambdaQuery(ConfTaskDO.class)
                .eq(ConfTaskDO::getConferenceId, conferenceId)
                .notIn(ConfTaskDO::getTaskStatus, "COMPLETED", "CANCELLED")
                .isNotNull(ConfTaskDO::getPrincipalUserId)).stream()
                .collect(Collectors.groupingBy(ConfTaskDO::getPrincipalUserId, Collectors.counting()));
        Set<Long> seen = new HashSet<>();
        return eligibleAssignees(task, null).stream().filter(r -> seen.add(r.getUserId()))
                .map(item -> TaskAssigneeCandidateRespDTO.builder()
                        .userId(item.getUserId())
                        .memberName(item.getMemberName())
                        .memberEmail(item.getMemberEmail())
                        .affiliation(item.getAffiliation())
                        .openTasks(counts.getOrDefault(item.getUserId(), 0L).intValue())
                        .roleCode(item.getRoleCode())
                        .roleName(item.getRoleName())
                        .committeeType(item.getCommitteeType())
                        .committeeName(item.getCommitteeName())
                        .build())
                .toList();
    }

    private boolean assignable(ConfTaskDO task) {
        return assignableStatus(task.getTaskStatus());
    }

    private boolean assignableStatus(String status) {
        return status != null && Set.of("NOT_STARTED", "IN_PROGRESS", "REJECTED").contains(status);
    }

    private List<ConfMemberRoleDO> eligibleAssignees(ConfTaskDO task, Long target) {
        var codes = committeeRoleDefMapper.selectList(Wrappers.lambdaQuery(ConfCommitteeRoleDefDO.class)
                .eq(ConfCommitteeRoleDefDO::getStatus, 1)
                .eq(ConfCommitteeRoleDefDO::getCanAssignTask, 1)
                .eq(StringUtils.hasText(task.getPrincipalRole()), ConfCommitteeRoleDefDO::getRoleCode, task.getPrincipalRole()))
                .stream().map(ConfCommitteeRoleDefDO::getRoleCode).toList();
        if (codes.isEmpty()) return List.of();
        var query = Wrappers.lambdaQuery(ConfMemberRoleDO.class)
                .eq(ConfMemberRoleDO::getConferenceId, task.getConferenceId())
                .eq(ConfMemberRoleDO::getMemberStatus, "ACTIVE")
                .in(ConfMemberRoleDO::getRoleCode, codes)
                .eq(target != null, ConfMemberRoleDO::getUserId, target)
                .orderByAsc(ConfMemberRoleDO::getMemberName, ConfMemberRoleDO::getId);
        if (target != null) query.last("for update");
        return memberRoleMapper.selectList(query);
    }

    @Override
    @Transactional
    public void assignTask(Long conferenceId, Long taskId, String currentUserId, TaskAssignReqDTO request) {
        if (request == null || request.getAssigneeUserId() == null) {
            throw new ClientException("Assignee user id is required");
        }
        ConfTaskDO snapshot = requireGeneratedTask(conferenceId, taskId);
        requireAssignmentAccess(conferenceId,currentUserId,snapshot);
        var memberRole = eligibleAssignees(snapshot, request.getAssigneeUserId()).stream().findFirst().orElse(null);
        var task = conferenceTaskMapper.selectOne(Wrappers.lambdaQuery(ConfTaskDO.class)
                .eq(ConfTaskDO::getConferenceId, conferenceId).eq(ConfTaskDO::getId, taskId).last("for update"));
        if (task == null || !assignable(task) || !java.util.Objects.equals(task.getPrincipalRole(), snapshot.getPrincipalRole())) {
            throw new ClientException("任务已结束、正在复核或角色已改变，请刷新");
        }
        requireAssignmentAccess(conferenceId,currentUserId,task);
        if (memberRole == null) {
            throw new ClientException("Assigned user is not an active committee member of this conference");
        }
        Long operatorId = parseLongSafely(currentUserId);
        Date now = new Date();
        Long oldPrincipalUserId = task.getPrincipalUserId();
        String oldPrincipalName = task.getPrincipalName();
        if (oldPrincipalUserId != null && !oldPrincipalUserId.equals(memberRole.getUserId())) {
            conferenceTaskMapper.revokeToolApprovals(conferenceId,taskId);
        }
        task.setPrincipalUserId(memberRole.getUserId());
        task.setPrincipalName(memberRole.getMemberName());
        task.setUpdateUser(operatorId);
        task.setUpdateTime(now);
        conferenceTaskMapper.updateById(task);
        writeGeneratedTaskLog(
                conferenceId,
                taskId,
                "ASSIGN_TASK",
                oldPrincipalUserId == null ? null : String.valueOf(oldPrincipalUserId),
                String.valueOf(memberRole.getUserId()),
                "from=" + (oldPrincipalName == null ? "Unassigned" : oldPrincipalName) + ", to=" + memberRole.getMemberName(),
                operatorId,
                resolveOperatorName(),
                now
        );
        evictGeneratedTaskCacheAfterCommit(conferenceId);
    }

    @Override
    @Transactional
    public void startTask(Long conferenceId, Long taskInstanceId, String currentUserId, TaskActionReqDTO command) {
        ConfTaskInstanceDO task = requireVisibleTask(conferenceId, taskInstanceId, currentUserId);
        if (!"PENDING".equals(task.getStatus())) {
            throw new ClientException("当前事务不是待处理状态，不能开始处理");
        }
        String before = task.getStatus();
        task.setStatus("PROCESSING");
        if (!StringUtils.hasText(task.getCurrentHandlerId())) {
            task.setCurrentHandlerId(currentUserId);
            task.setCurrentHandlerName(currentUserId);
        }
        task.setUpdatedAt(new Date());
        taskMapper.updateById(task);
        updateAssignments(task.getId(), "PROCESSING", true);
        writeLog(task, currentUserId, "START", command == null ? null : command.getComment(), before, "PROCESSING");
    }

    @Override
    @Transactional
    public TaskCompleteRespDTO completeTask(Long conferenceId, Long taskInstanceId, String currentUserId, TaskCompleteReqDTO command) {
        ConfTaskDO generatedTask = conferenceTaskMapper.selectOne(Wrappers.lambdaQuery(ConfTaskDO.class)
                .eq(ConfTaskDO::getId, taskInstanceId)
                .eq(ConfTaskDO::getConferenceId, conferenceId)
                .last("limit 1 for update"));
        if (generatedTask != null) {
            return completeGeneratedTask(conferenceId, generatedTask, currentUserId, command);
        }
        ConfTaskInstanceDO task = requireVisibleTask(conferenceId, taskInstanceId, currentUserId);
        if (!List.of("PENDING", "PROCESSING").contains(task.getStatus())) {
            throw new ClientException("该事务当前状态不能完成");
        }
        String before = task.getStatus();
        task.setStatus("COMPLETED");
        task.setCurrentHandlerId(currentUserId);
        task.setCurrentHandlerName(currentUserId);
        task.setUpdatedAt(new Date());
        taskMapper.updateById(task);
        updateAssignments(task.getId(), "COMPLETED", false);
        writeLog(task, currentUserId, "COMPLETE", command == null ? null : command.getCompletionDesc(), before, "COMPLETED");
        return TaskCompleteRespDTO.builder()
                .taskId(task.getId())
                .taskStatus("COMPLETED")
                .completionDesc(command == null ? null : command.getCompletionDesc())
                .completedBy(parseLongSafely(currentUserId))
                .completedByName(resolveOperatorName())
                .submittedAt(task.getUpdatedAt())
                .actualEndTime(task.getUpdatedAt())
                .build();
    }

    @Override
    @Transactional
    public void transferTask(Long conferenceId, Long taskInstanceId, String currentUserId, TaskActionReqDTO command) {
        memberRoleService.requireOrganizer(conferenceId, currentUserId);
        ConfTaskInstanceDO task = requireTask(conferenceId, taskInstanceId);
        ConfCommitteeDO committee = resolveCommitteeAssignee(conferenceId, command);
        String assigneeEmail = committee.getEmail().trim().toLowerCase();
        String assigneeName = StringUtils.hasText(committee.getName()) ? committee.getName().trim() : assigneeEmail;
        String roleCode = StringUtils.hasText(committee.getRole()) ? committee.getRole().trim().toUpperCase() : null;

        assignmentMapper.insert(ConfTaskAssignmentDO.builder()
                .taskInstanceId(task.getId())
                .conferenceId(conferenceId)
                .assigneeType("USER")
                .assigneeUserId(assigneeEmail)
                .assigneeUserName(assigneeName)
                .assigneeRoleCode(roleCode)
                .status("ASSIGNED")
                .assignedBy(currentUserId)
                .assignedAt(new Date())
                .createdAt(new Date())
                .updatedAt(new Date())
                .build());

        task.setCurrentHandlerId(assigneeEmail);
        task.setCurrentHandlerName(assigneeName);
        task.setUpdatedAt(new Date());
        taskMapper.updateById(task);
        writeLog(task, currentUserId, "TRANSFER", command == null ? null : command.getComment(), task.getStatus(), task.getStatus());
    }

    @Override
    public void rejectTask(Long conferenceId, Long taskInstanceId, String currentUserId, TaskActionReqDTO command) {
        changeStatus(conferenceId, taskInstanceId, currentUserId, "REJECTED", "REJECT", command);
    }

    @Override
    public void cancelTask(Long conferenceId, Long taskInstanceId, String currentUserId, TaskActionReqDTO command) {
        memberRoleService.requireOrganizer(conferenceId, currentUserId);
        changeStatus(conferenceId, taskInstanceId, currentUserId, "CANCELLED", "CANCEL", command);
    }

    @Override
    public void addComment(Long conferenceId, Long taskInstanceId, String currentUserId, TaskActionReqDTO command) {
        ConfTaskInstanceDO task = requireVisibleTask(conferenceId, taskInstanceId, currentUserId);
        writeLog(task, currentUserId, "COMMENT", command == null ? null : command.getComment(), task.getStatus(), task.getStatus());
    }

    @Override
    public List<TaskActionLogRespDTO> listTaskLogs(Long conferenceId, Long taskInstanceId, String currentUserId) {
        requireVisibleTask(conferenceId, taskInstanceId, currentUserId);
        return actionLogMapper.selectList(Wrappers.lambdaQuery(ConfTaskActionLogDO.class)
                        .eq(ConfTaskActionLogDO::getConferenceId, conferenceId)
                        .eq(ConfTaskActionLogDO::getTaskInstanceId, taskInstanceId)
                        .orderByAsc(ConfTaskActionLogDO::getCreatedAt))
                .stream().map(this::toLogResp).toList();
    }

    @Override
    @Transactional
    public void waiveTask(Long conferenceId, Long taskId, String actor, String reason) {
        memberRoleService.requireOrganizer(conferenceId,actor);
        if (!StringUtils.hasText(reason) || reason.length()>400) throw new ClientException("请提供不超过400字的不适用原因");
        var task=conferenceTaskMapper.selectOne(Wrappers.lambdaQuery(ConfTaskDO.class)
                .eq(ConfTaskDO::getConferenceId,conferenceId).eq(ConfTaskDO::getId,taskId).last("for update"));
        if (task==null || !assignable(task) || !Integer.valueOf(0).equals(task.getIsCore())) {
            throw new ClientException("仅未完成、非核心且未送审的任务允许标为不适用");
        }
        if (conferenceTaskMapper.openWork(conferenceId,taskId)>0) throw new ClientException("请先处理未完成的子任务");
        if (TaskGate.sendsMail(task)) {
            var plan=mailPlans.selectOne(Wrappers.query(new com.jxl.ai.intelliconf.dao.entity.ConfTaskMailPlanDO())
                    .eq("conference_id",conferenceId).eq("task_id",taskId).last("for update"));
            if (plan!=null) {
                if (Set.of("SENT","SENDING","UNCERTAIN","PARTIAL").contains(plan.getStatus()))
                    throw new ClientException("请先核对邮件执行结果");
                plan.setStatus("CANCELLED");
                plan.setErrorMessage(reason);
                mailPlans.updateById(plan);
            }
        }
        Date now=new Date();
        Long operator=parseLongSafely(actor);
        conferenceTaskMapper.update(null,Wrappers.lambdaUpdate(ConfTaskDO.class)
                .eq(ConfTaskDO::getConferenceId,conferenceId).eq(ConfTaskDO::getId,taskId)
                .set(ConfTaskDO::getTaskStatus,"CANCELLED").set(ConfTaskDO::getCompletionDesc,reason)
                .set(ConfTaskDO::getUpdateTime,now));
        writeGeneratedTaskLog(conferenceId,taskId,"WAIVE",task.getTaskStatus(),"CANCELLED",reason,operator,resolveOperatorName(),now);
        recalculateStageProgress(conferenceId,task.getStageId(),operator,now);
        evictGeneratedTaskCacheAfterCommit(conferenceId);
    }

    @Override
    @Transactional
    public void finishMailTask(Long conferenceId, Long taskId) {
        var task = requireGeneratedTask(conferenceId, taskId);
        if (!TaskGate.sendsMail(task) || !assignable(task)) return;
        var sent = mailPlans.selectOne(Wrappers.query(new com.jxl.ai.intelliconf.dao.entity.ConfTaskMailPlanDO())
                .eq("conference_id", conferenceId).eq("task_id", taskId).eq("status", "SENT").eq("fail_count", 0)
                .gt("recipient_count", 0).apply("success_count = recipient_count"));
        if (sent == null) return;
        Date now = new Date();
        var patch = ConfTaskDO.builder().taskStatus("COMPLETED").actualEndTime(now).submittedAt(now)
                .completedByName("SYSTEM_MAIL").completionDesc("全部已审核收件人发送成功").updateTime(now).build();
        if (conferenceTaskMapper.update(patch, Wrappers.lambdaUpdate(ConfTaskDO.class)
                .eq(ConfTaskDO::getId, taskId).eq(ConfTaskDO::getConferenceId, conferenceId)
                .eq(ConfTaskDO::getTaskStatus, task.getTaskStatus())) != 1) return;
        writeGeneratedTaskLog(conferenceId, taskId, "MAIL_COMPLETE", task.getTaskStatus(), "COMPLETED",
                patch.getCompletionDesc(), null, "SYSTEM_MAIL", now);
        recalculateStageProgress(conferenceId, task.getStageId(), null, now);
        evictGeneratedTaskCacheAfterCommit(conferenceId);
    }

    private boolean matchesReviewer(Long selected,Long actor,boolean fallback) {
        return selected==null ? fallback : selected.equals(actor);
    }

    private boolean mayReview(Long conf,Long id,String actor) {
        return matchesReviewer(conferenceTaskMapper.designatedReviewer(conf,id),parseLongSafely(actor),isReviewer(conf,actor));
    }

    private boolean isReviewer(Long conferenceId, String actor) {
        return memberRoleService.isOrganizer(conferenceId, actor)
                || memberRoleService.hasRole(conferenceId, actor, "GENERAL_CHAIR");
    }

    @Override
    @Transactional
    public void reviewGeneratedTask(Long conferenceId, Long taskId, String actor, boolean approve, String comment,int revision) {
        var task = conferenceTaskMapper.selectOne(Wrappers.lambdaQuery(ConfTaskDO.class)
                .eq(ConfTaskDO::getConferenceId, conferenceId).eq(ConfTaskDO::getId, taskId).last("for update"));
        if (task == null) throw new ClientException("任务不存在");
        var operator = parseLongSafely(actor);
        requireConferenceTaskViewPermission(conferenceId, actor);
        if (conferenceTaskMapper.toolConferenceOpen(conferenceId)!=1) throw new ClientException("会议已归档");
        TaskGate.checkReview(task, operator, mayReview(conferenceId, taskId, actor), comment);
        Date now = new Date();
        if (approve) {
            taskGate.check(task, now);
            validateGeneratedTaskCompletionCondition(conferenceId, task, actor, null);
        }
        reviews.decide(task,operator,revision,approve,comment.trim());
        String state = approve ? "COMPLETED" : "REJECTED";
        var patch = ConfTaskDO.builder().taskStatus(state).reviewedBy(operator)
                .reviewedByName(resolveOperatorName()).reviewedAt(now).reviewComment(comment.trim())
                .actualEndTime(approve ? now : null).updateUser(operator).updateTime(now).build();
        if (conferenceTaskMapper.update(patch, Wrappers.lambdaUpdate(ConfTaskDO.class)
                .eq(ConfTaskDO::getId, taskId).eq(ConfTaskDO::getConferenceId, conferenceId)
                .eq(ConfTaskDO::getTaskStatus, "PENDING_REVIEW")) != 1) throw new ClientException("审核状态已变化");
        writeGeneratedTaskLog(conferenceId, taskId, approve ? "APPROVE" : "REJECT",
                "PENDING_REVIEW", state, comment.trim(), operator, resolveOperatorName(), now);
        recalculateStageProgress(conferenceId, task.getStageId(), operator, now);
        evictGeneratedTaskCacheAfterCommit(conferenceId);
    }

    private TaskCompleteRespDTO completeGeneratedTask(Long conferenceId,
                                                      ConfTaskDO task,
                                                      String currentUserId,
                                                      TaskCompleteReqDTO command) {
        requireConferenceTaskViewPermission(conferenceId, currentUserId);
        validateGeneratedTaskCompletionPermission(conferenceId, task, currentUserId);
        requireHandoffRole(task,currentUserId);
        validateGeneratedTaskStatus(task);
        taskGate.check(task, new Date());
        if (TaskGate.sendsMail(task)) throw new ClientException("发送任务由邮件计划按实际发送结果完成");
        boolean pending = TaskGate.needsReview(task);
        if (pending && (command == null || !StringUtils.hasText(command.getCompletionDesc()))) {
            throw new ClientException("请填写提交说明");
        }
        String next = pending ? "PENDING_REVIEW" : "COMPLETED";
        validateGeneratedTaskCompletionCondition(conferenceId, task, currentUserId, command);
        if (pending) reviews.submit(task,parseLongSafely(currentUserId),command.getCompletionDesc(),command.getCompletionUrl());

        String oldStatus = task.getTaskStatus();
        Date now = new Date();
        Long operatorId = parseLongSafely(currentUserId);
        String operatorName = resolveOperatorName();
        ConfTaskDO update = new ConfTaskDO();
        update.setTaskStatus(next);
        update.setCompletionDesc(command == null ? null : command.getCompletionDesc());
        update.setCompletionUrl(command == null ? null : command.getCompletionUrl());
        update.setCompletedBy(operatorId);
        update.setCompletedByName(operatorName);
        if (EvidenceCheck.supports(task.getTaskCode()) && Integer.valueOf(1).equals(task.getNeedReview())
                && ConferenceTaskConstant.COMPLETION_TYPE_SYSTEM_CHECK.equals(resolveCompletionType(task))) {
            update.setReviewedBy(operatorId);
            update.setReviewedByName(operatorName);
            update.setReviewedAt(now);
            update.setReviewComment(command.getCompletionDesc().trim());
        }
        update.setSubmittedAt(now);
        update.setActualEndTime(pending ? null : now);
        if (task.getActualStartTime() == null) {
            update.setActualStartTime(now);
            task.setActualStartTime(now);
        }
        update.setUpdateUser(operatorId);
        update.setUpdateTime(now);
        int updatedRows = conferenceTaskMapper.update(update, Wrappers.lambdaUpdate(ConfTaskDO.class)
                .set(pending && update.getCompletionUrl()==null, ConfTaskDO::getCompletionUrl, null)
                .set(pending, ConfTaskDO::getReviewComment, update.getReviewComment())
                .set(pending, ConfTaskDO::getReviewedAt, update.getReviewedAt())
                .set(pending, ConfTaskDO::getReviewedBy, update.getReviewedBy())
                .set(pending, ConfTaskDO::getReviewedByName, update.getReviewedByName())
                .eq(ConfTaskDO::getId, task.getId())
                .eq(ConfTaskDO::getConferenceId, conferenceId));
        if (updatedRows < 1) {
            throw new ClientException("任务状态已变化，请刷新后重试");
        }
        task.setTaskStatus(next);
        task.setCompletionDesc(command == null ? null : command.getCompletionDesc());
        task.setCompletionUrl(command == null ? null : command.getCompletionUrl());
        task.setCompletedBy(operatorId);
        task.setCompletedByName(operatorName);
        task.setSubmittedAt(now);
        task.setActualEndTime(pending ? null : now);
        task.setUpdateUser(operatorId);
        task.setUpdateTime(now);

        writeGeneratedTaskLog(conferenceId, task.getId(), pending ? "SUBMIT" : "COMPLETE_TASK",
                oldStatus, next, task.getCompletionDesc(), operatorId, operatorName, now);
        StageProgressResult progressResult = recalculateStageProgress(conferenceId, task.getStageId(), operatorId, now);
        evictGeneratedTaskCacheAfterCommit(conferenceId);
        return TaskCompleteRespDTO.builder()
                .taskId(task.getId())
                .taskStatus(task.getTaskStatus())
                .completionDesc(task.getCompletionDesc())
                .completedBy(task.getCompletedBy())
                .completedByName(task.getCompletedByName())
                .submittedAt(task.getSubmittedAt())
                .actualEndTime(task.getActualEndTime())
                .stageId(task.getStageId())
                .stageProgress(progressResult.progress())
                .coreTasksCompleted(progressResult.coreTasksCompleted())
                .build();
    }

    @Override
    public void applyPlannedTasks(Long id, String actor, List<com.jxl.ai.intelliconf.core.workflow.OrganizerPlan.Item> items) {
        requireStaffManagement(id,actor);
        var stages = buildStageMap(loadConferenceStages(id));
        Date now = new Date();
        Long user = parseLongSafely(actor);
        for (var item : items) {
            var definition = ConfTaskDefDO.builder().id(item.template()).taskCode(item.code()).taskName(item.name())
                    .taskDesc(item.description()).taskType(item.type()).defaultRole(item.role())
                    .completionType(item.completion()).needReview(item.review()).isCore(item.core())
                    .sortOrder(item.order()).build();
            insertOrUpdateTask(id, stages.get(item.stage()), definition,
                    new Date[]{item.start(), item.end()}, user, now);
        }
        var activeCodes = items.stream().map(com.jxl.ai.intelliconf.core.workflow.OrganizerPlan.Item::stage).collect(Collectors.toSet());
        for (var stage : stages.values()) {
            if (activeCodes.contains(stage.getStageCode())) recalculateStageProgress(id,stage.getId(),user,now);
        }
        evictGeneratedTaskCacheAfterCommit(id);
    }

    private boolean insertOrUpdateTask(Long conferenceId,
                                       ConfStageDO stage,
                                       ConfTaskDefDO taskDef,
                                       Date[] plannedTime,
                                       Long operatorId,
                                       Date now) {
        ConfTaskDO existing = conferenceTaskMapper.selectOne(Wrappers.lambdaQuery(ConfTaskDO.class)
                .eq(ConfTaskDO::getConferenceId, conferenceId)
                .eq(ConfTaskDO::getTaskCode, taskDef.getTaskCode())
                .last("limit 1"));
        String principalRole = StringUtils.hasText(taskDef.getDefaultRole())
                ? taskDef.getDefaultRole()
                : taskDef.getDefaultAssigneeRole();
        String completionType = StringUtils.hasText(taskDef.getCompletionType())
                ? taskDef.getCompletionType()
                : ConferenceTaskConstant.COMPLETION_TYPE_MANUAL_CONFIRM;
        if (existing == null) {
            ConfTaskDO task = ConfTaskDO.builder()
                    .conferenceId(conferenceId)
                    .stageId(stage.getId())
                    .taskDefId(taskDef.getId())
                    .stageCode(stage.getStageCode())
                    .taskCode(taskDef.getTaskCode())
                    .taskName(taskDef.getTaskName())
                    .taskDesc(taskDef.getTaskDesc())
                    .taskType(taskDef.getTaskType())
                    .principalRole(principalRole)
                    .plannedStartTime(plannedTime[0])
                    .plannedEndTime(plannedTime[1])
                    .taskStatus("NOT_STARTED")
                    .priority("MEDIUM")
                    .riskLevel("NORMAL")
                    .isCore(defaultFlag(taskDef.getIsCore()))
                    .completionType(completionType)
                    .needReview(defaultFlag(taskDef.getNeedReview()))
                    .sortOrder(taskDef.getSortOrder() == null ? 0 : taskDef.getSortOrder())
                    .createUser(operatorId)
                    .updateUser(operatorId)
                    .createTime(now)
                    .updateTime(now)
                    .build();
            conferenceTaskMapper.insert(task);
            return true;
        }

        ConfTaskDO update = new ConfTaskDO();
        if (Set.of("COMPLETED", "CANCELLED", "PENDING_REVIEW").contains(existing.getTaskStatus())) return false;
        if (TaskGate.sendsMail(existing) && (!java.util.Objects.equals(existing.getPlannedStartTime(), plannedTime[0])
                || !java.util.Objects.equals(existing.getPlannedEndTime(), plannedTime[1]))) {
            var plan = mailPlans.selectOne(Wrappers.query(new com.jxl.ai.intelliconf.dao.entity.ConfTaskMailPlanDO())
                    .eq("conference_id", conferenceId).eq("task_id", existing.getId()).last("for update"));
            if (plan != null && "SENDING".equals(plan.getStatus())) throw new ClientException("存在发送中邮件，请稍后调整日期");
            if (plan != null && "APPROVED".equals(plan.getStatus())) {
                plan.setStatus(plan.getSuccessCount() > 0 ? "PARTIAL" : "PENDING_REVIEW");
                plan.setPlannedSendTime(plannedTime[0]);
                plan.setErrorMessage("日程已调整，请重新核对");
                mailPlans.updateById(plan);
            }
        }
        update.setTaskStatus(plannedTime[0].after(now) ? "NOT_STARTED" : "IN_PROGRESS");
        update.setRiskLevel(plannedTime[1].before(now) ? "OVERDUE" : "NORMAL");
        update.setStageId(stage.getId());
        update.setTaskDefId(taskDef.getId());
        update.setStageCode(stage.getStageCode());
        update.setTaskName(taskDef.getTaskName());
        update.setTaskDesc(taskDef.getTaskDesc());
        update.setTaskType(taskDef.getTaskType());
        update.setPrincipalRole(principalRole);
        update.setPlannedStartTime(plannedTime[0]);
        update.setPlannedEndTime(plannedTime[1]);
        update.setIsCore(defaultFlag(taskDef.getIsCore()));
        update.setCompletionType(completionType);
        update.setNeedReview(defaultFlag(taskDef.getNeedReview()));
        update.setSortOrder(taskDef.getSortOrder() == null ? 0 : taskDef.getSortOrder());
        update.setUpdateUser(operatorId);
        update.setUpdateTime(now);
        conferenceTaskMapper.update(update, Wrappers.lambdaUpdate(ConfTaskDO.class)
                .eq(ConfTaskDO::getId, existing.getId()));
        return false;
    }

    private List<ConferenceTaskRespDTO> listGeneratedTasksByConference(Long conferenceId, List<ConfStageDO> stages) {
        Map<Long, Integer> stageOrderMap = stages.stream()
                .collect(Collectors.toMap(ConfStageDO::getId, item -> item.getStageOrder() == null ? Integer.MAX_VALUE : item.getStageOrder(), (left, right) -> left));
        return conferenceTaskMapper.selectList(Wrappers.lambdaQuery(ConfTaskDO.class)
                        .eq(ConfTaskDO::getConferenceId, conferenceId))
                .stream()
                .sorted(Comparator
                        .comparing((ConfTaskDO item) -> stageOrderMap.getOrDefault(item.getStageId(), Integer.MAX_VALUE))
                        .thenComparing(item -> item.getSortOrder() == null ? Integer.MAX_VALUE : item.getSortOrder())
                        .thenComparing(ConfTaskDO::getId))
                .map(this::toGeneratedTaskResp)
                .toList();
    }

    private void requireAssignmentAccess(Long conferenceId,String actor,ConfTaskDO task) {
        var conference=requireConferenceTaskViewPermission(conferenceId,actor);
        if ("ARCHIVED".equals(conference.getCurrentState())) throw new ClientException("会议已归档");
        if (!memberRoleService.canManageStaff(conferenceId,actor)
                && !memberRoleService.currentLead(conferenceId,actor,task.getPrincipalUserId(),task.getPrincipalRole())) {
            throw new ClientException("仅管理人员或当前负责人可以转交任务");
        }
    }

    private void requireStaffManagement(Long conferenceId, String actor) {
        var conference = requireConferenceTaskViewPermission(conferenceId, actor);
        memberRoleService.requireStaffManager(conferenceId, actor);
        if ("ARCHIVED".equals(conference.getCurrentState())) throw new ClientException("会议已归档");
    }

    private ConferenceDO requireConferenceForGeneratedTasks(Long conferenceId) {
        ConferenceDO conference = conferenceMapper.selectOne(Wrappers.lambdaQuery(ConferenceDO.class)
                .eq(ConferenceDO::getId, conferenceId)
                .eq(ConferenceDO::getDelFlag, 0)
                .last("limit 1"));
        if (conference == null) {
            throw new ClientException("Conference not found");
        }
        conferencePermissionService.requireAtLeastRole(conferenceId, ConferenceRole.COMMITTEE);
        if ("ARCHIVED".equals(conference.getCurrentState())) throw new ClientException("已归档会议不可重新生成或指派任务");
        return conference;
    }

    private ConferenceDO requireConferenceTaskViewPermission(Long conferenceId, String currentUserId) {
        ConferenceDO conference = conferenceMapper.selectOne(Wrappers.lambdaQuery(ConferenceDO.class)
                .eq(ConferenceDO::getId, conferenceId)
                .eq(ConferenceDO::getDelFlag, 0)
                .last("limit 1"));
        if (conference == null) {
            throw new ClientException("Conference not found");
        }
        memberRoleService.requireMember(conferenceId, currentUserId);
        return conference;
    }

    private List<ConfStageDO> loadConferenceStages(Long conferenceId) {
        List<ConfStageDO> stages = stageMapper.selectList(Wrappers.lambdaQuery(ConfStageDO.class)
                .eq(ConfStageDO::getConferenceId, conferenceId)
                .orderByAsc(ConfStageDO::getStageOrder));
        if (stages.isEmpty()) {
            throw new ClientException("Conference stage instances have not been generated");
        }
        return stages;
    }

    private List<ConfStageDefDO> loadEnabledStageDefs() {
        return stageDefMapper.selectList(Wrappers.lambdaQuery(ConfStageDefDO.class)
                .eq(ConfStageDefDO::getStatus, 1)
                .orderByAsc(ConfStageDefDO::getStageOrder)
                .orderByAsc(ConfStageDefDO::getId));
    }

    private List<ConfTaskDefDO> loadEnabledTaskDefs(List<ConfStageDefDO> stageDefs) {
        Map<Long, ConfStageDefDO> stageDefMap = stageDefs.stream()
                .collect(Collectors.toMap(ConfStageDefDO::getId, item -> item, (left, right) -> left));
        List<ConfTaskDefDO> taskDefs = taskDefMapper.selectList(Wrappers.lambdaQuery(ConfTaskDefDO.class)
                .eq(ConfTaskDefDO::getStatus, 1)
                .in(!stageDefMap.isEmpty(), ConfTaskDefDO::getStageDefId, stageDefMap.keySet())
                .orderByAsc(ConfTaskDefDO::getSortOrder)
                .orderByAsc(ConfTaskDefDO::getId));
        if (taskDefs.isEmpty()) {
            throw new ClientException("No enabled task templates found");
        }
        return taskDefs;
    }

    private Map<String, ConfStageDO> buildStageMap(List<ConfStageDO> stages) {
        return stages.stream()
                .collect(Collectors.toMap(ConfStageDO::getStageCode, item -> item, (left, right) -> left));
    }

    private List<ConferenceTaskRespDTO> buildTaskPreview(ConferenceDO conference,
                                                         List<ConfStageDO> stages,
                                                         List<ConfStageDefDO> stageDefs,
                                                         List<ConfTaskDefDO> taskDefs) {
        Map<String, ConfStageDO> stageMap = buildStageMap(stages);
        Map<Long, ConfStageDefDO> stageDefMap = stageDefs.stream()
                .collect(Collectors.toMap(ConfStageDefDO::getId, item -> item, (left, right) -> left));
        Map<Long, Integer> stageOrderMap = stages.stream()
                .collect(Collectors.toMap(ConfStageDO::getId, item -> item.getStageOrder() == null ? Integer.MAX_VALUE : item.getStageOrder(), (left, right) -> left));
        List<ConferenceTaskRespDTO> preview = new ArrayList<>();
        for (ConfTaskDefDO taskDef : taskDefs) {
            ConfStageDefDO stageDef = stageDefMap.get(taskDef.getStageDefId());
            if (stageDef == null) {
                throw new ClientException("Task template cannot match enabled stage template, taskCode=" + taskDef.getTaskCode());
            }
            ConfStageDO stage = stageMap.get(stageDef.getStageCode());
            if (stage == null) {
                throw new ClientException("Conference stage instance missing for stageCode=" + stageDef.getStageCode());
            }
            Date[] plannedTime = calculateTaskPlannedTime(conference, stage, taskDef);
            preview.add(ConferenceTaskRespDTO.builder()
                    .conferenceId(conference.getId())
                    .stageId(stage.getId())
                    .stageCode(stage.getStageCode())
                    .taskCode(taskDef.getTaskCode())
                    .taskName(taskDef.getTaskName())
                    .taskDesc(taskDef.getTaskDesc())
                    .taskType(taskDef.getTaskType())
                    .completionType(StringUtils.hasText(taskDef.getCompletionType()) ? taskDef.getCompletionType() : ConferenceTaskConstant.COMPLETION_TYPE_MANUAL_CONFIRM)
                    .principalRole(StringUtils.hasText(taskDef.getDefaultRole()) ? taskDef.getDefaultRole() : taskDef.getDefaultAssigneeRole())
                    .plannedStartTime(plannedTime[0])
                    .plannedEndTime(plannedTime[1])
                    .taskStatus(resolvePreviewTaskStatus(stage))
                    .status(resolvePreviewTaskStatus(stage))
                    .priority("MEDIUM")
                    .riskLevel("NORMAL")
                    .isCore(defaultFlag(taskDef.getIsCore()))
                    .needReview(defaultFlag(taskDef.getNeedReview()))
                    .sortOrder(taskDef.getSortOrder() == null ? 0 : taskDef.getSortOrder())
                    .build());
        }
        return preview.stream()
                .sorted(Comparator
                        .comparing((ConferenceTaskRespDTO item) -> stageOrderMap.getOrDefault(item.getStageId(), Integer.MAX_VALUE))
                        .thenComparing(item -> item.getSortOrder() == null ? Integer.MAX_VALUE : item.getSortOrder())
                        .thenComparing(ConferenceTaskRespDTO::getTaskCode))
                .toList();
    }

    private String resolvePreviewTaskStatus(ConfStageDO stage) {
        Date now = new Date();
        if ("CONFERENCE_STARTUP".equals(stage.getStageCode())
                && stage.getPlannedStartTime() != null
                && !now.before(stage.getPlannedStartTime())) {
            return "IN_PROGRESS";
        }
        return "NOT_STARTED";
    }

    private List<ConferenceTaskRespDTO> getGeneratedTasksFromCache(Long conferenceId) {
        String cacheKey = buildGeneratedTaskCacheKey(conferenceId);
        try {
            String cachedValue = stringRedisTemplate.opsForValue().get(cacheKey);
            if (!StringUtils.hasText(cachedValue)) {
                return null;
            }
            return JSON.parseObject(cachedValue, new TypeReference<List<ConferenceTaskRespDTO>>() {
            });
        } catch (Exception ex) {
            log.warn("Read conference task cache failed, conferenceId={}, message={}", conferenceId, ex.getMessage());
            stringRedisTemplate.delete(cacheKey);
            return null;
        }
    }

    private void putGeneratedTasksToCache(Long conferenceId, List<ConferenceTaskRespDTO> tasks) {
        try {
            stringRedisTemplate.opsForValue().set(
                    buildGeneratedTaskCacheKey(conferenceId),
                    JSON.toJSONString(tasks),
                    TASK_CACHE_TTL_MINUTES,
                    TimeUnit.MINUTES
            );
        } catch (Exception ex) {
            log.warn("Write conference task cache failed, conferenceId={}, message={}", conferenceId, ex.getMessage());
        }
    }

    private void evictGeneratedTaskCache(Long conferenceId) {
        try {
            stringRedisTemplate.delete(List.of(buildGeneratedTaskCacheKey(conferenceId), RedisCacheConstant.CONFERENCE_STAGE_LIST_KEY + conferenceId));
        } catch (Exception ex) {
            log.warn("Delete conference task cache failed, conferenceId={}, message={}", conferenceId, ex.getMessage());
        }
    }

    private String buildGeneratedTaskCacheKey(Long conferenceId) {
        return RedisCacheConstant.CONFERENCE_TASK_LIST_KEY + conferenceId;
    }

    private Date[] calculateTaskPlannedTime(ConferenceDO conference, ConfStageDO stage, ConfTaskDefDO taskDef) {
        Date stageStart = stage.getPlannedStartTime();
        Date stageEnd = stage.getPlannedEndTime();
        if (stageStart == null || stageEnd == null) {
            throw new ClientException("Stage planned time is missing, stageCode=" + stage.getStageCode());
        }
        if (!StringUtils.hasText(taskDef.getOffsetBase())) {
            return new Date[]{stageStart, stageEnd};
        }
        Date baseTime = resolveBaseTime(conference, stage, taskDef.getOffsetBase());
        if (baseTime == null) {
            return new Date[]{stageStart, stageEnd};
        }
        Date plannedStart = taskDef.getStartOffsetDays() == null ? stageStart : plusDays(baseTime, taskDef.getStartOffsetDays());
        Date plannedEnd = taskDef.getEndOffsetDays() == null ? stageEnd : plusDays(baseTime, taskDef.getEndOffsetDays());
        if (plannedStart.after(plannedEnd)) {
            log.warn("Task planned time fallback to stage time, conferenceId={}, taskCode={}, stageCode={}",
                    conference.getId(), taskDef.getTaskCode(), stage.getStageCode());
            return new Date[]{stageStart, stageEnd};
        }
        return new Date[]{StageRules.clamp(plannedStart, stageStart, stageEnd), StageRules.clamp(plannedEnd, stageStart, stageEnd)};
    }

    private Date resolveBaseTime(ConferenceDO conference, ConfStageDO stage, String offsetBase) {
        return switch (offsetBase) {
            case "CONFERENCE_CREATE_TIME" -> conference.getCreateTime();
            case "PAPER_SUBMISSION_DEADLINE" -> conference.getPaperSubmissionDeadline();
            case "NOTIFICATION_OF_ACCEPTANCE" -> conference.getNotificationOfAcceptance();
            case "CAMERA_READY_SUBMISSION" -> conference.getCameraReadySubmission();
            case "EARLY_BIRD_REGISTRATION" -> conference.getEarlyBirdRegistration();
            case "CONFERENCE_START_DATE" -> conference.getConferenceStartDate();
            case "CONFERENCE_END_DATE" -> conference.getConferenceEndDate();
            case "STAGE_START_TIME" -> stage.getPlannedStartTime();
            case "STAGE_END_TIME" -> stage.getPlannedEndTime();
            default -> null;
        };
    }

    private ConfTaskDO requireGeneratedTask(Long conferenceId, Long taskId) {
        ConfTaskDO task = conferenceTaskMapper.selectOne(Wrappers.lambdaQuery(ConfTaskDO.class)
                .eq(ConfTaskDO::getId, taskId)
                .eq(ConfTaskDO::getConferenceId, conferenceId)
                .last("limit 1"));
        if (task == null) {
            throw new ClientException("Task not found");
        }
        return task;
    }

    private void validateGeneratedTaskCompletionPermission(Long conferenceId, ConfTaskDO task, String currentUserId) {
        if (memberRoleService.isOrganizer(conferenceId, currentUserId)) {
            return;
        }
        if (memberRoleService.currentLead(conferenceId,currentUserId,task.getPrincipalUserId(),task.getPrincipalRole())) {
            return;
        }
        throw new ClientException("You do not have permission to complete this task");
    }

    private void validateGeneratedTaskViewPermission(Long conferenceId, ConfTaskDO task, String currentUserId) {
        if (memberRoleService.canManageStaff(conferenceId, currentUserId)) {
            return;
        }
        Long currentUserIdValue = parseLongSafely(currentUserId);
        if (memberRoleService.currentLead(conferenceId,currentUserId,task.getPrincipalUserId(),task.getPrincipalRole())) {
            return;
        }
        if ("PENDING_REVIEW".equals(task.getTaskStatus()) && mayReview(conferenceId,task.getId(),currentUserId)) return;
        throw new ClientException("无权查看任务");
    }

    private void validateGeneratedTaskStatus(ConfTaskDO task) {
        String status = task.getTaskStatus();
        if (ConferenceTaskConstant.TASK_STATUS_COMPLETED.equals(status)) {
            throw new ClientException("Task is already completed");
        }
        if (ConferenceTaskConstant.TASK_STATUS_CANCELLED.equals(status)) {
            throw new ClientException("Cancelled task cannot be completed");
        }
        if (!Set.of(
                ConferenceTaskConstant.TASK_STATUS_NOT_STARTED,
                ConferenceTaskConstant.TASK_STATUS_IN_PROGRESS,
                ConferenceTaskConstant.TASK_STATUS_REJECTED
        ).contains(status)) {
            throw new ClientException("Current task status does not allow completion");
        }
    }

    private void validateGeneratedTaskCompletionCondition(Long conferenceId, ConfTaskDO task,
                                                          String currentUserId, TaskCompleteReqDTO command) {
        String completionType = resolveCompletionType(task);
        if (ConferenceTaskConstant.COMPLETION_TYPE_MANUAL_CONFIRM.equals(completionType)) {
            return;
        }
        if (ConferenceTaskConstant.COMPLETION_TYPE_FILE_UPLOAD.equals(completionType)) {
            if (ConferenceTaskConstant.TASK_CODE_IMPORT_POTENTIAL_AUTHOR_LIST.equals(task.getTaskCode())) {
                long importSuccessCount = taskAttachmentMapper.selectCount(Wrappers.lambdaQuery(ConfTaskAttachmentDO.class)
                        .eq(ConfTaskAttachmentDO::getConferenceId, conferenceId)
                        .eq(ConfTaskAttachmentDO::getTaskId, task.getId())
                        .eq(ConfTaskAttachmentDO::getProcessType, ConferenceTaskConstant.ATTACHMENT_PROCESS_TYPE_POTENTIAL_AUTHOR_IMPORT)
                        .in(ConfTaskAttachmentDO::getProcessStatus,
                                ConferenceTaskConstant.ATTACHMENT_PROCESS_STATUS_SUCCESS,
                                ConferenceTaskConstant.ATTACHMENT_PROCESS_STATUS_PARTIAL_SUCCESS)
                        .gt(ConfTaskAttachmentDO::getSuccessCount, 0));
                if (importSuccessCount < 1) {
                    throw new ClientException("潜在作者名单尚未成功导入，请先上传并解析有效名单文件。");
                }
                return;
            }
            long attachmentCount = taskAttachmentMapper.selectCount(Wrappers.lambdaQuery(ConfTaskAttachmentDO.class)
                    .eq(ConfTaskAttachmentDO::getConferenceId, conferenceId)
                    .eq(ConfTaskAttachmentDO::getTaskId, task.getId()));
            if (attachmentCount < 1) {
                throw new ClientException("This task requires at least one uploaded file before completion");
            }
            return;
        }
        if (ConferenceTaskConstant.COMPLETION_TYPE_SYSTEM_CHECK.equals(completionType)) {
            TaskSystemCheckRespDTO systemCheck = buildSystemCheckResp(task, currentUserId);
            if (!Boolean.TRUE.equals(systemCheck.getCanComplete())) {
                throw new ClientException(systemCheck.getMessage());
            }
            if (Boolean.TRUE.equals(systemCheck.getEvidenceRequired())) {
                if (command == null || !StringUtils.hasText(command.getCompletionDesc())) {
                    throw new ClientException("请填写人工核对结论");
                }
                if (!systemCheck.getEvidenceId().equals(command.getEvidenceId())) {
                    throw new ClientException("证明材料已变化，请重新核对");
                }
            }
            return;
        }
        throw new ClientException("Unsupported completion type: " + completionType);
    }

    private String resolveCompletionType(ConfTaskDO task) {
        if (OrganizerPlan.MATERIALS.containsKey(task.getTaskCode()) && taskGate.usesLedger(task.getConferenceId()))
            return "SYSTEM_CHECK";
        return StringUtils.hasText(task.getCompletionType())
                ? task.getCompletionType()
                : ConferenceTaskConstant.COMPLETION_TYPE_MANUAL_CONFIRM;
    }

    private void requireHandoffRole(ConfTaskDO task,String actor) {
        if ((!OrganizerPlan.RESULT_FLOW.contains(task.getTaskCode()) && !OrganizerPlan.MATERIALS.containsKey(task.getTaskCode()))
                || !taskGate.usesLedger(task.getConferenceId())) return;
        var roles = memberRoleService.getRoleCodes(task.getConferenceId(),actor);
        if (!roles.contains("ORGANIZER") && !roles.contains(task.getPrincipalRole())) {
            throw new ClientException("交接岗位已变更，请联系组织者重新指派");
        }
    }

    private TaskSystemCheckRespDTO buildSystemCheckResp(ConfTaskDO task, String currentUserId) {
        String material=OrganizerPlan.MATERIALS.get(task.getTaskCode());
        if ((material!=null || "TRACK_AUTHOR_REGISTRATION".equals(task.getTaskCode())) && taskGate.usesLedger(task.getConferenceId())) {
            String role=material==null ? "REGISTRATION_CHAIR" : "PUBLICATION_CHAIR";
            if (memberRoleService.canManageStaff(task.getConferenceId(),currentUserId)
                    && !memberRoleService.isOrganizer(task.getConferenceId(),currentUserId)
                    && !memberRoleService.hasRole(task.getConferenceId(),currentUserId,role)) {
                return TaskSystemCheckRespDTO.builder().taskCode(task.getTaskCode()).checkType("SYSTEM_CHECK")
                        .canComplete(false).message("请指派有效的"+(material==null?"注册主席":"出版主席")+"核对稿号，或由组织者办理").build();
            }
            requireHandoffRole(task,currentUserId);
            String kind=material==null ? "REGISTRATION" : material;
            var coverage=taskGate.coverage(task.getConferenceId(),kind);
            String issue=coverage.issue();
            return TaskSystemCheckRespDTO.builder().taskCode(task.getTaskCode()).checkType("SYSTEM_CHECK")
                    .missingPaperNumbers(coverage.missing())
                    .pendingExceptionNumbers(coverage.missing().isEmpty() ? List.of() : taskGate.pendingExceptions(task.getConferenceId(),kind))
                    .resultVersion(taskGate.batchVersion(task.getConferenceId()))
                    .message(issue!=null ? issue : coverage.zeroAccepted() ? "已签收，本批零录用，无需逐稿核对" : "全部录用稿已满足本项要求或获批例外")
                    .canComplete(issue==null).build();
        }
        if (!ConferenceTaskConstant.TASK_CODE_CONFIRM_CONFERENCE_COMMITTEE.equals(task.getTaskCode())) {
            Long conferenceId = task.getConferenceId();
            ConfTaskAttachmentDO latest = taskAttachmentMapper.selectOne(Wrappers.lambdaQuery(ConfTaskAttachmentDO.class)
                    .eq(ConfTaskAttachmentDO::getConferenceId, conferenceId)
                    .eq(ConfTaskAttachmentDO::getTaskId, task.getId())
                    .orderByDesc(ConfTaskAttachmentDO::getId).last("limit 1"));
            long unfinished = EvidenceCheck.CLOSE.equals(task.getTaskCode())
                    ? conferenceTaskMapper.selectCount(Wrappers.lambdaQuery(ConfTaskDO.class)
                    .eq(ConfTaskDO::getConferenceId, conferenceId)
                    .ne(ConfTaskDO::getId, task.getId())
                    .eq(ConfTaskDO::getIsCore, 1)
                    .notIn(ConfTaskDO::getTaskStatus, ConferenceTaskConstant.TASK_STATUS_COMPLETED,
                            ConferenceTaskConstant.TASK_STATUS_CANCELLED)) : 0;
            var result=EvidenceCheck.evaluate(task, latest, parseLongSafely(currentUserId),
                    memberRoleService.isOrganizer(conferenceId, currentUserId)
                        || (EvidenceCheck.chairCheck(task)
                            && java.util.Objects.equals(task.getPrincipalUserId(),parseLongSafely(currentUserId))
                            && memberRoleService.hasRole(conferenceId,currentUserId,"GENERAL_CHAIR")), unfinished);
            if ("FINAL_READINESS_CHECK".equals(task.getTaskCode())) {
                String issue=taskGate.programIssue(conferenceId,task.getTaskCode());
                if (issue!=null) {
                    result.setCanComplete(false);
                    result.setMessage(issue+"。请在议程与现场核对筹备缺口。");
                }
            }
            if (EvidenceCheck.CLOSE.equals(task.getTaskCode())) {
                String issue=taskGate.closingIssue(conferenceId);
                if (issue==null && unfinished==0 && taskGate.usesLedger(conferenceId)) {
                    long remaining=conferenceTaskMapper.selectCount(Wrappers.lambdaQuery(ConfTaskDO.class)
                            .eq(ConfTaskDO::getConferenceId,conferenceId).ne(ConfTaskDO::getId,task.getId())
                            .notIn(ConfTaskDO::getTaskStatus,"COMPLETED","CANCELLED"));
                    if (remaining>0) issue="请先办结或按权限取消剩余 "+remaining+" 项任务";
                }
                if (issue!=null) {
                    result.setCanComplete(false);
                    result.setMessage(issue+"。请核对交付清单与工作台。");
                }
            }
            return result;
        }
        List<ConfCommitteeRoleDefDO> requiredRoles = committeeRoleDefMapper.selectList(Wrappers.lambdaQuery(ConfCommitteeRoleDefDO.class)
                .eq(ConfCommitteeRoleDefDO::getStatus, 1)
                .eq(ConfCommitteeRoleDefDO::getIsRequired, 1)
                .orderByAsc(ConfCommitteeRoleDefDO::getSortOrder)
                .orderByAsc(ConfCommitteeRoleDefDO::getId));
        Map<String, ConfCommitteeRoleDefDO> roleMap = requiredRoles.stream()
                .collect(Collectors.toMap(ConfCommitteeRoleDefDO::getRoleCode, item -> item, (left, right) -> left));
        Set<String> activeRoleCodes = memberRoleMapper.selectList(Wrappers.lambdaQuery(ConfMemberRoleDO.class)
                        .select(ConfMemberRoleDO::getRoleCode)
                        .eq(ConfMemberRoleDO::getConferenceId, task.getConferenceId())
                        .eq(ConfMemberRoleDO::getMemberStatus, ConferenceTaskConstant.MEMBER_STATUS_ACTIVE))
                .stream()
                .map(ConfMemberRoleDO::getRoleCode)
                .filter(StringUtils::hasText)
                .collect(Collectors.toCollection(HashSet::new));
        List<TaskSystemCheckRespDTO.MissingRequiredRoleRespDTO> missingRoles = requiredRoles.stream()
                .filter(item -> !activeRoleCodes.contains(item.getRoleCode()))
                .map(item -> TaskSystemCheckRespDTO.MissingRequiredRoleRespDTO.builder()
                        .roleCode(item.getRoleCode())
                        .roleName(item.getRoleName())
                        .build())
                .toList();
        int requiredRoleCount = roleMap.size();
        int acceptedRequiredRoleCount = requiredRoleCount - missingRoles.size();
        boolean canComplete = requiredRoleCount > 0 && missingRoles.isEmpty();
        return TaskSystemCheckRespDTO.builder()
                .taskCode(task.getTaskCode())
                .checkType(resolveCompletionType(task))
                .canComplete(canComplete)
                .requiredRoleCount(requiredRoleCount)
                .acceptedRequiredRoleCount(acceptedRequiredRoleCount)
                .missingRequiredRoles(missingRoles)
                .message(canComplete
                        ? "必需委员会角色已就位"
                        : requiredRoleCount == 0 ? "未配置必需角色，请先配置" : "仍有必需角色未就位")
                .build();
    }

    private StageProgressResult recalculateStageProgress(Long conferenceId, Long stageId, Long operatorId, Date now) {
        List<ConfTaskDO> tasks = conferenceTaskMapper.selectList(Wrappers.lambdaQuery(ConfTaskDO.class)
                .eq(ConfTaskDO::getConferenceId, conferenceId)
                .eq(ConfTaskDO::getStageId, stageId));
        ConfStageDO stage = stageMapper.selectById(stageId);
        var summary = StageRules.evaluate(tasks, stage.getPlannedStartTime(), stage.getPlannedEndTime(), now);
        BigDecimal progress = summary.progress();
        boolean coreTasksCompleted = tasks.stream()
                .filter(item -> defaultFlag(item.getIsCore()) == 1)
                .filter(item -> !ConferenceTaskConstant.TASK_STATUS_CANCELLED.equals(item.getTaskStatus()))
                .allMatch(item -> ConferenceTaskConstant.TASK_STATUS_COMPLETED.equals(item.getTaskStatus()));
        ConfStageDO update = new ConfStageDO();
        update.setProgress(progress);
        update.setStageStatus(summary.status());
        update.setIsCurrent("IN_PROGRESS".equals(summary.status()) ? 1 : 0);
        if ("COMPLETED".equals(summary.status()) && stage.getActualEndTime() == null) update.setActualEndTime(now);
        if ("IN_PROGRESS".equals(summary.status()) && stage.getActualStartTime() == null) update.setActualStartTime(now);
        update.setUpdateTime(now);
        stageMapper.update(update, Wrappers.lambdaUpdate(ConfStageDO.class)
                .eq(ConfStageDO::getId, stageId)
                .eq(ConfStageDO::getConferenceId, conferenceId));
        conferenceTaskMapper.syncConferenceState(conferenceId);
        return new StageProgressResult(progress, coreTasksCompleted);
    }

    private void writeGeneratedTaskLog(Long conferenceId,
                                       Long taskId,
                                       String operationType,
                                       String oldValue,
                                       String newValue,
                                       String remark,
                                       Long operatorId,
                                       String operatorName,
                                       Date operationTime) {
        taskLogMapper.insert(ConfTaskLogDO.builder()
                .conferenceId(conferenceId)
                .taskId(taskId)
                .operationType(operationType)
                .oldValue(oldValue)
                .newValue(newValue)
                .operatorId(operatorId)
                .operatorName(operatorName)
                .operationTime(operationTime)
                .remark(remark)
                .build());
    }

    private String resolveOperatorName() {
        return StringUtils.hasText(com.jxl.ai.intelliconf.common.biz.user.UserContext.getRealName())
                ? com.jxl.ai.intelliconf.common.biz.user.UserContext.getRealName()
                : com.jxl.ai.intelliconf.common.biz.user.UserContext.getUsername();
    }

    private Integer defaultFlag(Integer value) {
        return value == null ? 0 : value;
    }

    private Long parseLongSafely(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private Date plusDays(Date baseTime, int offsetDays) {
        LocalDateTime localDateTime = LocalDateTime.ofInstant(baseTime.toInstant(), ZoneId.systemDefault()).plusDays(offsetDays);
        return Date.from(localDateTime.atZone(ZoneId.systemDefault()).toInstant());
    }

    private void changeStatus(Long conferenceId, Long taskInstanceId, String currentUserId, String status, String action, TaskActionReqDTO command) {
        ConfTaskInstanceDO task = requireVisibleTask(conferenceId, taskInstanceId, currentUserId);
        String before = task.getStatus();
        task.setStatus(status);
        task.setUpdatedAt(new Date());
        taskMapper.updateById(task);
        writeLog(task, currentUserId, action, command == null ? null : command.getComment(), before, status);
    }

    private ConfTaskInstanceDO requireVisibleTask(Long conferenceId, Long taskInstanceId, String currentUserId) {
        if (!visibilityService.canViewTask(conferenceId, taskInstanceId, currentUserId)) {
            throw new ClientException("当前用户无权查看该事务");
        }
        return requireTask(conferenceId, taskInstanceId);
    }

    private ConfTaskInstanceDO requireTask(Long conferenceId, Long taskInstanceId) {
        if (conferenceTaskMapper.selectCount(Wrappers.lambdaQuery(ConfTaskDO.class)
                .eq(ConfTaskDO::getConferenceId, conferenceId).eq(ConfTaskDO::getId, taskInstanceId)) > 0) {
            throw new ClientException("该编号属于阶段任务，请使用工作台的指派或审核操作");
        }
        ConfTaskInstanceDO task = taskMapper.selectById(taskInstanceId);
        if (task == null || !conferenceId.equals(task.getConferenceId())) {
            throw new ClientException("事务不存在");
        }
        return task;
    }

    private ConfCommitteeDO resolveCommitteeAssignee(Long conferenceId, TaskActionReqDTO command) {
        if (command == null) {
            throw new ClientException("请选择要分派的委员会成员");
        }
        ConfCommitteeDO committee = null;
        if (command.getTargetCommitteeId() != null) {
            committee = committeeMapper.selectOne(Wrappers.lambdaQuery(ConfCommitteeDO.class)
                    .eq(ConfCommitteeDO::getId, command.getTargetCommitteeId())
                    .eq(ConfCommitteeDO::getConfId, conferenceId)
                    .eq(ConfCommitteeDO::getDelFlag, 0)
                    .last("limit 1"));
        }
        if (committee == null && StringUtils.hasText(command.getTargetUserId())) {
            committee = committeeMapper.selectOne(Wrappers.lambdaQuery(ConfCommitteeDO.class)
                    .eq(ConfCommitteeDO::getConfId, conferenceId)
                    .eq(ConfCommitteeDO::getEmail, command.getTargetUserId().trim().toLowerCase())
                    .eq(ConfCommitteeDO::getDelFlag, 0)
                    .last("limit 1"));
        }
        if (committee == null) {
            throw new ClientException("目标处理人不是当前会议的委员会成员");
        }
        return committee;
    }

    private void updateAssignments(Long taskId, String status, boolean accepted) {
        List<ConfTaskAssignmentDO> assignments = assignmentMapper.selectList(Wrappers.lambdaQuery(ConfTaskAssignmentDO.class)
                .eq(ConfTaskAssignmentDO::getTaskInstanceId, taskId));
        for (ConfTaskAssignmentDO assignment : assignments) {
            assignment.setStatus(status);
            if (accepted) {
                assignment.setAcceptedAt(new Date());
            }
            if ("COMPLETED".equals(status)) {
                assignment.setCompletedAt(new Date());
            }
            assignment.setUpdatedAt(new Date());
            assignmentMapper.updateById(assignment);
        }
    }

    private void writeLog(ConfTaskInstanceDO task, String userId, String action, String comment, String before, String after) {
        actionLogMapper.insert(ConfTaskActionLogDO.builder()
                .taskInstanceId(task.getId())
                .conferenceId(task.getConferenceId())
                .operatorId(userId)
                .operatorName(userId)
                .operatorRoleCode(memberRoleService.isOrganizer(task.getConferenceId(), userId) ? "ORGANIZER" : null)
                .actionType(action)
                .comment(comment)
                .beforeStatus(before)
                .afterStatus(after)
                .createdAt(new Date())
                .build());
    }

    private ConferenceTaskRespDTO toGeneratedTaskResp(ConfTaskDO task) {
        return ConferenceTaskRespDTO.builder()
                .taskId(task.getId())
                .taskInstanceId(task.getId())
                .conferenceId(task.getConferenceId())
                .stageId(task.getStageId())
                .stageCode(task.getStageCode())
                .taskCode(task.getTaskCode())
                .taskName(task.getTaskName())
                .taskDesc(task.getTaskDesc())
                .taskType(task.getTaskType())
                .completionType(task.getCompletionType())
                .principalRole(task.getPrincipalRole())
                .principalUserId(task.getPrincipalUserId())
                .principalName(task.getPrincipalName())
                .plannedStartTime(task.getPlannedStartTime())
                .plannedEndTime(task.getPlannedEndTime())
                .actualStartTime(task.getActualStartTime())
                .actualEndTime(task.getActualEndTime())
                .taskStatus(task.getTaskStatus())
                .status(task.getTaskStatus())
                .priority(task.getPriority())
                .riskLevel(task.getRiskLevel())
                .isCore(task.getIsCore())
                .needReview(task.getNeedReview())
                .sortOrder(task.getSortOrder())
                .completionDesc(task.getCompletionDesc())
                .completionUrl(task.getCompletionUrl())
                .completedBy(task.getCompletedBy())
                .completedByName(task.getCompletedByName())
                .submittedAt(task.getSubmittedAt())
                .requiresSubmission(TaskGate.needsReview(task))
                .reviewComment(task.getReviewComment())
                .reviewedByName(task.getReviewedByName())
                .createdAt(task.getCreateTime())
                .updatedAt(task.getUpdateTime())
                .build();
    }

    private List<ConferenceTaskRespDTO> filterGeneratedTasksByVisibility(Long conferenceId,
                                                                         String currentUserId,
                                                                         List<ConferenceTaskRespDTO> tasks, java.util.Map<Long,Long> designated) {
        if (memberRoleService.canManageStaff(conferenceId, currentUserId)) {
            return tasks;
        }
        Long currentUserIdValue = parseLongSafely(currentUserId);
        if (currentUserIdValue == null) {
            return List.of();
        }
        boolean reviewer = isReviewer(conferenceId, currentUserId);
        var roles=memberRoleService.getRoleCodes(conferenceId,currentUserId);
        return tasks.stream()
                .filter(item -> (currentUserIdValue.equals(item.getPrincipalUserId())
                        && (!StringUtils.hasText(item.getPrincipalRole()) || roles.contains(item.getPrincipalRole())))
                        || (matchesReviewer(designated.get(item.getTaskId()),currentUserIdValue,reviewer) && "PENDING_REVIEW".equals(item.getTaskStatus())))
                .toList();
    }

    private ConferenceTaskRespDTO toResp(ConfTaskInstanceDO task) {
        ConfTaskAssignmentDO assignment = assignmentMapper.selectOne(Wrappers.lambdaQuery(ConfTaskAssignmentDO.class)
                .eq(ConfTaskAssignmentDO::getTaskInstanceId, task.getId())
                .orderByDesc(ConfTaskAssignmentDO::getId)
                .last("limit 1"));
        return ConferenceTaskRespDTO.builder()
                .taskInstanceId(task.getId())
                .conferenceId(task.getConferenceId())
                .milestoneId(task.getMilestoneId())
                .nodeCode(task.getNodeCode())
                .taskCode(task.getTaskCode())
                .taskName(task.getTaskName())
                .taskDesc(task.getTaskDesc())
                .taskType(task.getTaskType())
                .priority(task.getPriority())
                .status(task.getStatus())
                .dueTime(task.getDueTime())
                .jumpUrl(task.getJumpUrl())
                .currentHandlerId(task.getCurrentHandlerId())
                .currentHandlerName(task.getCurrentHandlerName())
                .assigneeType(assignment == null ? null : assignment.getAssigneeType())
                .assigneeUserId(assignment == null ? null : assignment.getAssigneeUserId())
                .assigneeUserName(assignment == null ? null : assignment.getAssigneeUserName())
                .assigneeRoleCode(assignment == null ? null : assignment.getAssigneeRoleCode())
                .createdAt(task.getCreatedAt())
                .updatedAt(task.getUpdatedAt())
                .build();
    }

    private TaskActionLogRespDTO toLogResp(ConfTaskActionLogDO log) {
        return TaskActionLogRespDTO.builder()
                .id(log.getId())
                .taskInstanceId(log.getTaskInstanceId())
                .operatorId(log.getOperatorId())
                .operatorName(log.getOperatorName())
                .operatorRoleCode(log.getOperatorRoleCode())
                .actionType(log.getActionType())
                .comment(log.getComment())
                .beforeStatus(log.getBeforeStatus())
                .afterStatus(log.getAfterStatus())
                .createdAt(log.getCreatedAt())
                .build();
    }

    private record StageProgressResult(BigDecimal progress, boolean coreTasksCompleted) {
    }
}
