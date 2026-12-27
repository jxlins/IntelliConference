package com.jxl.ai.intelliconf.core.workflow;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.dao.mapper.ConfTaskMapper;
import com.jxl.ai.intelliconf.dao.mapper.ConferenceMapper;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;

@Service
@RequiredArgsConstructor
public class TaskInbox {
    private final JdbcTemplate db;
    private final ConferenceMemberRoleService members;
    private final ConfTaskMapper tasks;
    private final ConferenceMapper conferences;

    public record Notice(String key,String kind,long taskId,String title,long time,boolean read) {}
    private record Task(long id,String code,String name,String state,Long lead,long assignment) {
        boolean open() { return Set.of("NOT_STARTED","IN_PROGRESS","REJECTED").contains(state); }
        boolean mine(long user) { return Objects.equals(lead,user); }
    }
    private static long userId(String actor) {
        try { return Long.parseLong(actor); }
        catch (NumberFormatException ex) { throw new ClientException("请重新登录"); }
    }
    private static long millis(Timestamp time) { return time==null ? 0 : time.getTime(); }
    private static String key(String kind,long task,Object version) { return kind+":"+task+":"+version; }
    private static void add(List<Notice> rows,Set<String> seen,Task task,String kind,Object version,long time) {
        String event=key(kind,task.id(),version);
        rows.add(new Notice(event,kind,task.id(),task.name(),time,seen.contains(event)));
    }
    static String deadline(long now,long due) {
        if (due<now) return "OVERDUE";
        return due-now<=Duration.ofHours(24).toMillis() ? "DUE" : null;
    }

    // Preserve read markers, but reconstruct visibility from current membership and assignment on every request.
    @Transactional(readOnly=true)
    public List<Notice> list(long conf,String actor) {
        members.requireMember(conf,actor);
        if (tasks.toolConferenceOpen(conf)!=1) return List.of();
        long user=userId(actor);
        boolean owner=members.isOrganizer(conf,actor);
        boolean manager=members.canManageStaff(conf,actor);
        boolean reviewer=owner || members.hasRole(conf,actor,"GENERAL_CHAIR");
        var seen=new HashSet<>(db.queryForList("""
                SELECT event_key FROM conf_task_notice WHERE conference_id=? AND recipient_id=? AND read_at IS NOT NULL
                """,String.class,conf,user));
        var rows=new ArrayList<Notice>();
        var index=new HashMap<Long,Task>();
        long now=System.currentTimeMillis();
        db.query("""
                SELECT t.id,t.task_code,t.task_name,t.task_status,
                       CASE WHEN COALESCE(t.principal_role,'')='' OR EXISTS (
                           SELECT 1 FROM conf_member_role r WHERE r.conference_id=t.conference_id
                           AND r.user_id=t.principal_user_id AND r.member_status='ACTIVE' AND r.role_code=t.principal_role
                       ) THEN t.principal_user_id END AS principal_user_id,t.planned_end_time,
                       t.completed_by,t.submitted_at,t.reviewed_at,t.update_time,l.id AS assignment,l.operation_time,
                       l.old_value,l.new_value,route.reviewer_id,route.created_at AS routed,
                       (SELECT MAX(v.revision) FROM conf_task_review v WHERE v.conference_id=t.conference_id
                         AND v.task_id=t.id) AS version
                FROM conf_task t LEFT JOIN conf_task_log l ON l.id=(SELECT MAX(a.id) FROM conf_task_log a
                    WHERE a.conference_id=t.conference_id AND a.task_id=t.id AND a.operation_type='ASSIGN_TASK')
                LEFT JOIN conf_task_review route ON route.conference_id=t.conference_id AND route.task_id=t.id AND route.revision=0
                WHERE t.conference_id=? AND t.task_status<>'CANCELLED'
                """,rs -> {
            var task=new Task(rs.getLong("id"),rs.getString("task_code"),rs.getString("task_name"),
                    rs.getString("task_status"),rs.getObject("principal_user_id",Long.class),rs.getLong("assignment"));
            index.put(task.id(),task);
            boolean mine=task.mine(user);
            long changed=millis(rs.getTimestamp("operation_time"));
            if (task.open() && mine && actor.equals(rs.getString("new_value"))) {
                add(rows,seen,task,rs.getString("old_value")==null ? "ASSIGN":"TRANSFER",task.assignment(),changed);
            }
            if (!mine && actor.equals(rs.getString("old_value"))) {
                String event="RELEASED:"+task.assignment();
                rows.add(new Notice(event,"RELEASED",0,"一项任务已移交新负责人",changed,seen.contains(event)));
            }
            Long selected=rs.getObject("reviewer_id",Long.class);
            boolean submitted=Objects.equals(user,rs.getObject("completed_by",Long.class));
            int version=rs.getInt("version");
            boolean review="PENDING_REVIEW".equals(task.state()) && !submitted && (selected==null ? reviewer : selected==user);
            if (review) add(rows,seen,task,"REVIEW",version+":"+millis(rs.getTimestamp("routed")),
                    Math.max(millis(rs.getTimestamp("submitted_at")),millis(rs.getTimestamp("routed"))));
            if ((mine || (submitted && manager)) && rs.getTimestamp("reviewed_at")!=null && version>0
                    && Set.of("REJECTED","COMPLETED").contains(task.state())) {
                add(rows,seen,task,"REJECTED".equals(task.state()) ? "RETURNED":"APPROVED",version,millis(rs.getTimestamp("reviewed_at")));
            }
            if (rs.getTimestamp("planned_end_time")!=null && (task.open() || "PENDING_REVIEW".equals(task.state()))) {
                long due=millis(rs.getTimestamp("planned_end_time"));
                String type=deadline(now,due);
                if (type!=null && ((mine && task.open()) || review || (manager && "OVERDUE".equals(type)))) {
                    add(rows,seen,task,type,due+":"+task.assignment(),type.equals("DUE") ? due-86400000L : due);
                }
            }
            if ("FAILED".equals(task.state()) && (mine || manager)) {
                long time=millis(rs.getTimestamp("update_time"));
                add(rows,seen,task,"ERROR",time,time);
            }
        },conf);
        db.query("""
                SELECT task_id,event_key,created_at FROM conf_task_notice
                WHERE conference_id=? AND recipient_id=? AND reminded_by IS NOT NULL
                """,rs -> {
            var task=index.get(rs.getLong(1));
            if (task!=null && task.open() && task.mine(user) &&
                    rs.getString(2).startsWith(key("REMIND",task.id(),task.assignment())+":")) {
                rows.add(new Notice(rs.getString(2),"REMIND",task.id(),task.name(),millis(rs.getTimestamp(3)),seen.contains(rs.getString(2))));
            }
        },conf,user);
        db.query("""
                SELECT w.task_id,w.id,w.title,w.created_at,w.action FROM conf_task_work w
                WHERE w.conference_id=? AND ((w.assignee=? AND w.action IN ('CREATE','TRANSFER')) OR w.action='DONE')
                AND NOT EXISTS (SELECT 1 FROM conf_task_work n WHERE n.conference_id=w.conference_id
                  AND n.task_id=w.task_id AND n.work_key=w.work_key AND n.revision>w.revision)
                """,rs -> {
            var task=index.get(rs.getLong(1));
            if (task!=null && task.open()) {
                if ("DONE".equals(rs.getString(5))) {
                    if (task.mine(user)) add(rows,seen,task,"WORK_DONE",rs.getLong(2),millis(rs.getTimestamp(4)));
                    return;
                }
                String event=key("WORK",task.id(),rs.getLong(2));
                rows.add(new Notice(event,"WORK",0,rs.getString(3),millis(rs.getTimestamp(4)),seen.contains(event)));
            }
        },conf,user);
        db.query("""
                SELECT task_id,id,state,actor,COALESCE(finished_at,created_at) FROM conf_tool_run
                WHERE conference_id=? AND task_id IS NOT NULL AND state IN ('FAILED','PARTIAL','PENDING_APPROVAL','APPROVED','REJECTED')
                """,rs -> {
            var task=index.get(rs.getLong(1));
            if (task==null || !task.open()) return;
            String state=rs.getString(3);
            boolean applicant=task.mine(user) && actor.equals(rs.getString(4));
            boolean failed=Set.of("FAILED","PARTIAL").contains(state);
            if (failed ? owner || applicant : ("PENDING_APPROVAL".equals(state) ? owner : applicant)) {
                add(rows,seen,task,failed ? "TOOL_ERROR" : "TOOL_"+state,rs.getLong(2),millis(rs.getTimestamp(5)));
            }
        },conf);
        db.query("""
                SELECT task_id,id,updated_at FROM conf_task_mail_plan
                WHERE conference_id=? AND status IN ('FAILED','PARTIAL','UNCERTAIN')
                """,rs -> {
            var task=index.get(rs.getLong(1));
            if (task!=null && task.open() && (owner || task.mine(user)))
                add(rows,seen,task,"MAIL_ERROR",rs.getLong(2)+":"+millis(rs.getTimestamp(3)),millis(rs.getTimestamp(3)));
        },conf);
        deliveries(conf,user,index,rows,seen);
        rows.sort(Comparator.comparing(Notice::read).thenComparing(Comparator.comparingLong(Notice::time).reversed())
                .thenComparing(Notice::key));
        return rows;
    }

    private void deliveries(long conf,long user,Map<Long,Task> index,List<Notice> rows,Set<String> seen) {
        var blocked=tasks.blockedTaskIds(conf);
        var completed=new HashMap<String,Long>();
        for (var task:index.values()) if ("COMPLETED".equals(task.state())) completed.put(task.code(),task.id());
        var links=new HashMap<Long,Set<Long>>();
        db.query("""
                SELECT to_task_id,from_task_id FROM conf_task_dep
                WHERE conference_id=? AND is_required=1 AND dep_type='FINISH_TO_START'
                """,rs -> { links.computeIfAbsent(rs.getLong(1),k->new HashSet<>()).add(rs.getLong(2)); },conf);
        var approved=new HashMap<Long,Long>();
        db.query("""
                SELECT task_id,decided_at FROM conf_task_review WHERE conference_id=? AND state='APPROVED'
                """,rs -> { approved.put(rs.getLong(1),millis(rs.getTimestamp(2))); },conf);
        var signed=new HashSet<String>();
        db.query("""
                SELECT target_id,source_id,receiver_id,received_at FROM conf_task_receipt WHERE conference_id=?
                """,rs -> {
            long target=rs.getLong(1),source=rs.getLong(2),receiver=rs.getLong(3);
            if (receiver==user) signed.add(target+":"+source);
            var upstream=index.get(source);
            if (upstream!=null && upstream.mine(user)) {
                add(rows,seen,upstream,"RECEIPT",target+":"+receiver,millis(rs.getTimestamp(4)));
            }
        },conf);
        for (var task:index.values()) {
            if (!task.open() || !task.mine(user) || blocked.contains(task.id())) continue;
            String previous=TaskGate.prerequisite(task.code());
            var sources=links.computeIfAbsent(task.id(),k->new HashSet<>());
            if (previous!=null) {
                if (!completed.containsKey(previous)) continue;
                sources.add(completed.get(previous));
            }
            for (var source:sources) if (approved.containsKey(source) && completed.containsValue(source)
                    && !signed.contains(task.id()+":"+source)) {
                add(rows,seen,task,"DELIVERY",source,approved.get(source));
            }
        }
    }

    @Transactional
    public boolean remind(long conf,long task,String actor,long expected) {
        var leads=db.queryForList("""
                SELECT principal_user_id FROM conf_task WHERE conference_id=? AND id=?
                AND task_status IN ('NOT_STARTED','IN_PROGRESS','REJECTED') FOR UPDATE
                """,Long.class,conf,task);
        members.requireStaffManager(conf,actor);
        if (tasks.toolConferenceOpen(conf)!=1 || leads.isEmpty() || !Objects.equals(leads.get(0),expected)
                || expected==userId(actor) || !members.isConferenceMember(conf,String.valueOf(expected))) {
            throw new ClientException("会议、任务或负责人已变化，不能催办本人或无效任务");
        }
        long assignment=db.queryForObject("""
                SELECT COALESCE(MAX(id),0) FROM conf_task_log WHERE conference_id=? AND task_id=? AND operation_type='ASSIGN_TASK'
                """,Long.class,conf,task);
        String zone=Objects.requireNonNullElse(conferences.meetingZone(conf),"Asia/Shanghai");
        String event=key("REMIND",task,assignment)+":"+LocalDate.now(ZoneId.of(zone));
        try {
            db.update("INSERT INTO conf_task_notice(conference_id,recipient_id,event_key,task_id,reminded_by) VALUES(?,?,?,?,?)",
                    conf,expected,event,task,userId(actor));
            return true;
        } catch (DuplicateKeyException retry) { return false; }
    }

    @Transactional
    public void read(long conf,String actor,List<String> keys) {
        var visible=new HashMap<String,Notice>();
        for (var entry:list(conf,actor)) visible.put(entry.key(),entry);
        if (keys==null || !visible.keySet().containsAll(keys)) throw new ClientException("消息已失效，请刷新");
        long user=userId(actor);
        var changes=keys.stream().distinct().filter(k->!visible.get(k).read())
                .map(k->new Object[]{conf,user,k,visible.get(k).taskId()}).toList();
        if (!changes.isEmpty()) db.batchUpdate("""
                INSERT INTO conf_task_notice(conference_id,recipient_id,event_key,task_id,read_at)
                VALUES(?,?,?,?,NOW()) ON DUPLICATE KEY UPDATE read_at=COALESCE(read_at,NOW())
                """,changes);
    }
}
