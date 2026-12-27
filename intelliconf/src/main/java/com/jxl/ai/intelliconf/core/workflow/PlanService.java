package com.jxl.ai.intelliconf.core.workflow;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import com.jxl.ai.intelliconf.service.ConferenceTaskService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PlanService {
    private final JdbcTemplate db;
    private final ConferenceMemberRoleService members;
    private final ConferenceTaskService workflow;
    private final ObjectMapper json;

    public record Profile(int revision, OrganizerPlan.Settings settings,PlanImpact expectedImpact) {
        public Profile(int revision,OrganizerPlan.Settings settings) { this(revision,settings,null); }
    }
    public record Handoff(String code,String description,String status,String assignee) {}
    public record Preview(Collection<OrganizerPlan.Window> stages, List<OrganizerPlan.Item> items,
                          List<OrganizerPlan.Excluded> skipped, List<String> warnings,
                          List<String> removed, List<String> missingRoles, int added, int retained,
                          List<Handoff> handoffs,PlanImpact impact) {}

    private void access(long id, String actor, boolean lock) {
        var state = db.queryForList("SELECT COALESCE(current_state,'') FROM conferences WHERE id=? AND del_flag=0"
                + (lock ? " FOR UPDATE" : ""),String.class,id);
        members.requireStaffManager(id,actor);
        if (state.isEmpty() || "ARCHIVED".equals(state.get(0))) throw new ClientException("会议不存在或已归档");
    }

    public Profile get(long id,String actor) {
        access(id,actor,false);
        return db.query("SELECT revision,settings FROM conf_workflow_profile WHERE conference_id=?", (rs,i) -> {
            try { return new Profile(rs.getInt(1),json.readValue(rs.getString(2), OrganizerPlan.Settings.class)); }
            catch (JsonProcessingException ex) { throw new ClientException("会议方案格式无效"); }
        },id).stream().findFirst().orElse(new Profile(0,null));
    }

    private OrganizerPlan build(OrganizerPlan.Settings settings) {
        var templates = db.query("""
                SELECT t.id,s.stage_code,t.task_code,t.task_name,t.task_desc,t.default_role,
                       t.task_type,t.completion_type,t.need_review,t.is_core,t.sort_order,
                       t.offset_base,t.start_offset_days,t.end_offset_days
                FROM conf_task_def t JOIN conf_stage_def s ON s.id=t.stage_def_id
                WHERE t.status=1 AND s.status=1 ORDER BY s.stage_order,t.sort_order,t.id
                """, (rs,i) -> new OrganizerPlan.Template(rs.getLong(1),rs.getString(2),rs.getString(3),
                rs.getString(4),rs.getString(5),rs.getString(6),rs.getString(7),rs.getString(8),rs.getInt(9),
                rs.getInt(10),rs.getInt(11),rs.getString(12),rs.getObject(13,Integer.class),rs.getObject(14,Integer.class)));
        var plan = new OrganizerPlan(settings,templates);
        if (plan.items.stream().map(OrganizerPlan.Item::code).distinct().count()!=plan.items.size()
                || plan.items.stream().noneMatch(item -> "CLOSE_CONFERENCE_PROJECT".equals(item.code()))) {
            throw new ClientException("任务模板重复或缺少关闭任务");
        }
        return plan;
    }

    @Transactional(readOnly=true)
    public Preview preview(long id,String actor,Profile profile) {
        access(id,actor,false);
        var plan = build(profile.settings());
        var codes = plan.items.stream().map(OrganizerPlan.Item::code).collect(Collectors.toSet());
        var active = db.queryForList("SELECT task_code FROM conf_task WHERE conference_id=? AND task_status<>'CANCELLED'",
                String.class,id);
        var removed = db.queryForList("""
                SELECT task_code,task_name FROM conf_task WHERE conference_id=? AND task_status NOT IN ('COMPLETED','CANCELLED')
                """,id).stream().filter(row -> !codes.contains(row.get("task_code"))).map(row -> row.get("task_name").toString()).toList();
        Map<String,Set<Long>> candidates = new HashMap<>();
        db.query("""
                SELECT r.role_code,r.user_id FROM conf_member_role r JOIN conf_committee_role_def d ON d.role_code=r.role_code
                WHERE r.conference_id=? AND r.member_status='ACTIVE' AND d.status=1 AND d.can_assign_task=1
                AND r.user_id IS NOT NULL
                """,rs -> { candidates.computeIfAbsent(rs.getString(1), k -> new HashSet<>()).add(rs.getLong(2)); },id);
        var missing = plan.items.stream().map(OrganizerPlan.Item::role).filter(Objects::nonNull)
                .distinct().filter(role -> !candidates.containsKey(role)).toList();
        var handoffs = new ArrayList<Handoff>();
        for (String code : OrganizerPlan.RESULT_FLOW) {
            var item = plan.items.stream().filter(i -> code.equals(i.code())).findFirst().orElse(null);
            if (item == null) continue;
            var eligible = candidates.getOrDefault(item.role(),Set.of());
            var current = db.query("""
                    SELECT task_status,principal_user_id,principal_name FROM conf_task
                    WHERE conference_id=? AND task_code=?
                    """,(rs,n) -> {
                Long lead = rs.getObject(2,Long.class);
                String state = "COMPLETED".equals(rs.getString(1)) ? "已完成"
                        : lead != null ? (eligible.contains(lead) ? "已指派" : "需改派")
                        : eligible.isEmpty() ? "岗位空缺" : "待指派";
                return new Handoff(code,item.description(),state,rs.getString(3));
            },id,code);
            handoffs.add(current.isEmpty() ? new Handoff(code,item.description(),
                    eligible.isEmpty() ? "岗位空缺" : "待指派",null) : current.get(0));
        }
        int retained = (int) active.stream().filter(codes::contains).count();
        return new Preview(plan.stages.values(),plan.items,plan.skipped,plan.warnings,removed,missing,codes.size()-retained,retained,
                handoffs,PlanImpact.inspect(db,id,plan));
    }

    @Transactional
    public void apply(long id,String actor,Profile profile) {
        access(id,actor,true);
        if (get(id,actor).revision()!=profile.revision()) throw new ClientException("方案已更新，请刷新重新预览");
        var plan = build(profile.settings());
        String payload;
        try { payload=json.writeValueAsString(plan.settings); }
        catch (JsonProcessingException e) { throw new ClientException("无法保存会议方案"); }
        var dates = plan.dates;
        var impact=PlanImpact.inspect(db,id,plan);
        if (impact.blocked()) throw new ClientException("方案存在阻断事项，请重新预览并处理冲突");
        if (profile.expectedImpact()!=null && !impact.equals(profile.expectedImpact()))
            throw new ClientException("预览后关联数据已变化，请重新预览并核对影响");
        com.jxl.ai.intelliconf.core.data.ShiftService.checkWindow(db,id,dates.get("start"),dates.get("end"));
        if (!plan.settings.has("papers") || !plan.settings.has("publication")) {
            db.update("""
                    UPDATE conf_paper_exception SET closed_at=NOW(),closed_by=?,close_note='方案已停用此项'
                    WHERE conference_id=? AND closed_at IS NULL AND decision IN ('PENDING','APPROVED')
                    AND (kind<>'REGISTRATION' OR ?=0)
                    """,actor,id,plan.settings.has("papers") ? 1 : 0);
        }
        db.update("""
                INSERT INTO conf_workflow_profile(conference_id,revision,settings,changed_by) VALUES(?,?,?,?)
                ON DUPLICATE KEY UPDATE revision=VALUES(revision),settings=VALUES(settings),changed_by=VALUES(changed_by)
                """,id,profile.revision()+1,payload,actor);
        db.update("""
                UPDATE conferences SET paper_submission_deadline=?,notification_of_acceptance=?,
                camera_ready_submission=?,early_bird_registration=?,conference_start_date=?,conference_end_date=?,
                setup_status='TASK_GENERATED' WHERE id=?
                """,dates.get("submission"),dates.get("notice"),dates.get("final"),dates.get("early"),dates.get("start"),dates.get("end"),id);
        var codes = plan.items.stream().map(OrganizerPlan.Item::code).collect(Collectors.toSet());
        var rows = db.queryForList("SELECT id,task_code,task_status,task_name FROM conf_task WHERE conference_id=? FOR UPDATE",id);
        for (var row : rows) {
            String state = row.get("task_status").toString();
            if (codes.contains(row.get("task_code")) || Set.of("COMPLETED","CANCELLED").contains(state)) continue;
            if (db.queryForObject("""
                    SELECT COUNT(*) FROM conf_task_work w WHERE conference_id=? AND task_id=?
                    AND action IN ('CREATE','TRANSFER') AND NOT EXISTS (
                        SELECT 1 FROM conf_task_work n WHERE n.conference_id=w.conference_id AND n.task_id=w.task_id
                        AND n.work_key=w.work_key AND n.revision>w.revision)
                    """,Integer.class,id,row.get("id"))>0) throw new ClientException("请先处理协作子任务："+row.get("task_name"));
            if ("PENDING_REVIEW".equals(state)) throw new ClientException("请先处理待审任务：" + row.get("task_name"));
            db.update("UPDATE conf_task SET task_status='CANCELLED',remark='PROFILE_EXCLUDED',update_time=NOW() WHERE id=?",row.get("id"));
        }
        if (!db.queryForList("SELECT id FROM conf_task_mail_plan WHERE conference_id=? AND status='SENDING' FOR UPDATE",id).isEmpty()) {
            throw new ClientException("请等待邮件发送完成后重新应用");
        }
        db.update("""
                UPDATE conf_task_mail_plan p JOIN conf_task t ON t.id=p.task_id
                SET p.status='CANCELLED',p.error_message='方案已排除此任务',p.updated_at=NOW()
                WHERE p.conference_id=? AND t.task_status='CANCELLED' AND p.status NOT IN ('SENT','UNCERTAIN')
                """,id);
        for (var item : plan.items) {
            int enabled=db.update("""
                    UPDATE conf_task SET task_status='NOT_STARTED',remark=NULL
                    WHERE conference_id=? AND task_code=? AND task_status='CANCELLED' AND remark='PROFILE_EXCLUDED'
                    """,id,item.code());
            if (enabled>0) db.update("""
                    UPDATE conf_task_mail_plan p JOIN conf_task t ON t.id=p.task_id
                    SET p.status=IF(p.success_count>0,'PARTIAL','PENDING_REVIEW'),p.planned_send_time=?,
                        p.error_message='方案恢复，请重新核对',p.updated_at=NOW()
                    WHERE p.conference_id=? AND t.task_code=? AND p.status='CANCELLED'
                    """,item.start(),id,item.code());
        }
        db.update("UPDATE conf_stage SET stage_order=-id,stage_status='CANCELLED',is_current=0 WHERE conference_id=?",id);
        for (var window : plan.stages.values()) {
            int changed = db.update("""
                    INSERT INTO conf_stage(conference_id,stage_def_id,stage_code,stage_name,stage_order,
                        planned_start_time,planned_end_time,stage_status,progress,is_current,create_time,update_time)
                    SELECT ?,d.id,d.stage_code,?,d.stage_order,?,?,'PLANNED',0,0,NOW(),NOW()
                    FROM conf_stage_def d WHERE d.stage_code=? AND d.status=1
                    ON DUPLICATE KEY UPDATE stage_order=VALUES(stage_order),stage_name=VALUES(stage_name),
                       planned_start_time=VALUES(planned_start_time),planned_end_time=VALUES(planned_end_time),update_time=NOW()
                    """,id,window.name(),window.start(),window.end(),window.code());
            if (changed==0) throw new ClientException("缺少阶段模板：" + window.name());
        }
        db.update("UPDATE conf_stage SET stage_order=100+ABS(stage_order) WHERE conference_id=? AND stage_order<0",id);
        workflow.applyPlannedTasks(id,actor,plan.items);
    }
}
