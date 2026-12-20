package com.jxl.ai.intelliconf.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jxl.ai.intelliconf.dao.entity.ConfTaskDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ConfTaskMapper extends BaseMapper<ConfTaskDO> {
    @Select("SELECT reviewer_id FROM conf_task_review WHERE conference_id=#{conf} AND task_id=#{id} AND revision=0")
    Long designatedReviewer(@Param("conf") long conf,@Param("id") long id);

    String OPEN_WORK = """
            SELECT COUNT(*) FROM conf_task_work w WHERE w.conference_id=#{conference}
              AND w.action IN ('CREATE','TRANSFER') AND NOT EXISTS (
                SELECT 1 FROM conf_task_work n WHERE n.conference_id=w.conference_id
                  AND n.task_id=w.task_id AND n.work_key=w.work_key AND n.revision>w.revision)
            """;

    @Select(OPEN_WORK + " AND w.task_id=#{task}")
    int openWork(@Param("conference") Long conference,@Param("task") Long task);

    @Select(OPEN_WORK + " AND w.assignee=#{actor}")
    int assignedWork(@Param("conference") Long conference,@Param("actor") Long actor);

    @Select("SELECT COUNT(*) FROM conferences WHERE id=#{id} AND del_flag=0 AND COALESCE(current_state,'')!='ARCHIVED'")
    int toolConferenceOpen(@Param("id") Long id);

    @Update("""
            UPDATE conf_tool_run SET state='INVALIDATED',finished_at=CURRENT_TIMESTAMP(3)
            WHERE conference_id=#{conference} AND task_id=#{task} AND state IN ('PENDING_APPROVAL','APPROVED')
            """)
    int revokeToolApprovals(@Param("conference") Long conference, @Param("task") Long task);

    @Select("""
            SELECT COUNT(*) FROM conf_workflow_profile profile WHERE profile.conference_id=#{id}
            AND (NOT EXISTS (SELECT 1 FROM conf_program p WHERE p.conference_id=profile.conference_id AND outcome<>'CANCELLED')
                 OR (#{actual}=1 AND EXISTS (SELECT 1 FROM conf_program p WHERE p.conference_id=profile.conference_id AND outcome='PLANNED')))
            """)
    int incompleteProgram(@Param("id") Long id,@Param("actual") boolean actual);

    @Select("""
            SELECT COUNT(*) FROM conf_workflow_profile p WHERE p.conference_id=#{id}
              AND (NOT EXISTS (SELECT 1 FROM conf_operation o WHERE o.conference_id=p.conference_id
                  AND o.kind=#{kind} AND o.state='CONFIRMED')
                OR EXISTS (SELECT 1 FROM conf_operation o WHERE o.conference_id=p.conference_id
                  AND o.kind=#{kind} AND o.state='OPEN'))
            """)
    int unresolvedRecords(@Param("id") Long id, @Param("kind") String kind);

    String BLOCKED_DEPENDENCIES = """
            FROM conf_task_dep d
            LEFT JOIN conf_task prior ON prior.conference_id = d.conference_id AND prior.id = d.from_task_id
            WHERE d.conference_id = #{conferenceId} AND d.is_required = 1
              AND d.dep_type = 'FINISH_TO_START'
              AND (prior.id IS NULL OR prior.task_status <> 'COMPLETED'
                OR (d.lag_days > 0 AND (prior.actual_end_time IS NULL
                    OR DATE_ADD(prior.actual_end_time, INTERVAL d.lag_days DAY) > CURRENT_TIMESTAMP)))
            """;

    @Select("SELECT DISTINCT d.to_task_id " + BLOCKED_DEPENDENCIES)
    java.util.Set<Long> blockedTaskIds(@Param("conferenceId") Long conferenceId);

    @Select("SELECT COUNT(*) " + BLOCKED_DEPENDENCIES + " AND d.to_task_id = #{taskId}")
    int outstandingDependencies(@Param("conferenceId") Long conferenceId, @Param("taskId") Long taskId);

    @Update("""
            UPDATE conferences c SET current_state = CASE
              WHEN EXISTS (SELECT 1 FROM conf_task t WHERE t.conference_id=c.id
                 AND t.task_code='CLOSE_CONFERENCE_PROJECT' AND t.task_status='COMPLETED')
               AND NOT EXISTS (SELECT 1 FROM conf_task t WHERE t.conference_id=c.id
                 AND t.task_status NOT IN ('COMPLETED','CANCELLED')) THEN 'ARCHIVED'
              WHEN c.conference_end_date <= CURRENT_TIMESTAMP THEN 'CONCLUDING'
              WHEN EXISTS (SELECT 1 FROM conf_stage s WHERE s.conference_id=c.id
                 AND s.stage_code <> 'CONFERENCE_STARTUP' AND s.planned_start_time <= CURRENT_TIMESTAMP)
                 THEN 'LIVE'
              ELSE 'PREPARING' END
            WHERE c.id=#{id} AND c.del_flag=0 AND c.setup_status='TASK_GENERATED'
              AND COALESCE(c.current_state,'') <> 'ARCHIVED'
            """)
    int syncConferenceState(@Param("id") Long id);

}
