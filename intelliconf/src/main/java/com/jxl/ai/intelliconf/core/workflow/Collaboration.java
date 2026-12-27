package com.jxl.ai.intelliconf.core.workflow;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.util.*;

@Service
@RequiredArgsConstructor
public class Collaboration {
    private final JdbcTemplate db;
    private final ConferenceMemberRoleService members;

    public record Command(@Size(max=36) String key, @PositiveOrZero int revision, @NotBlank String action,
                          @Size(max=150) String title, Long assignee, @NotBlank @Size(max=1000) String note,
                          @Size(max=1000) String material) {}
    public record Person(long id,String name) {}
    public record Entry(long taskId,String taskName,String key,int revision,String action,String title,
                        long assignee,long actor,String note,String material,String created,String instructions) {
        boolean open() { return action.equals("CREATE") || action.equals("TRANSFER"); }
    }
    public record Board(List<Entry> items,List<Person> people,List<String> transfers,boolean editable) {}
    private record Parent(Long lead,String status,boolean archived,String role) {
        boolean editable() {
            return !archived && Set.of("NOT_STARTED","IN_PROGRESS","REJECTED").contains(status);
        }
    }

    private Parent parent(long conf,long task,boolean lock) {
        var rows=db.query("""
                SELECT t.principal_user_id,t.task_status,c.current_state,t.principal_role FROM conf_task t
                JOIN conferences c ON c.id=t.conference_id AND c.del_flag=0
                WHERE t.conference_id=? AND t.id=?
                """+(lock ? " FOR UPDATE" : ""), (r,n)->new Parent(r.getObject(1,Long.class),
                r.getString(2),"ARCHIVED".equals(r.getString(3)),r.getString(4)),conf,task);
        if (rows.isEmpty()) throw new ClientException("会议任务不存在");
        return rows.get(0);
    }

    private List<Entry> entries(long conf,Long task,Long actor) {
        return db.query("""
                SELECT w.*,t.task_name,first_row.note AS instructions FROM conf_task_work w
                JOIN conf_task t ON t.id=w.task_id AND t.conference_id=w.conference_id
                JOIN conferences c ON c.id=t.conference_id AND c.del_flag=0
                JOIN conf_task_work first_row ON first_row.conference_id=w.conference_id AND first_row.task_id=w.task_id
                   AND first_row.work_key=w.work_key AND first_row.revision=1
                WHERE w.conference_id=? AND (? IS NULL OR w.task_id=?)
                AND (? IS NULL OR (w.assignee=? AND w.action IN ('CREATE','TRANSFER')
                    AND t.task_status IN ('NOT_STARTED','IN_PROGRESS','REJECTED')
                    AND COALESCE(c.current_state,'')<>'ARCHIVED' AND NOT EXISTS (
                       SELECT 1 FROM conf_task_work n WHERE n.conference_id=w.conference_id AND n.task_id=w.task_id
                       AND n.work_key=w.work_key AND n.revision>w.revision)))
                ORDER BY w.id DESC
                """,(r,n)->new Entry(r.getLong("task_id"),r.getString("task_name"),r.getString("work_key"),
                r.getInt("revision"),r.getString("action"),r.getString("title"),r.getLong("assignee"),
                r.getLong("actor"),r.getString("note"),r.getString("material"),r.getString("created_at"),
                r.getString("instructions")),conf,task,task,actor,actor);
    }

    private boolean manages(long conf,String actor,Parent parent) {
        return members.canManageStaff(conf,actor) || members.currentLead(conf,actor,parent.lead(),parent.role());
    }

    @Transactional(readOnly=true)
    public Board board(long conf,Long task,String actor) {
        members.requireMember(conf,actor);
        if (task==null) return new Board(entries(conf,null,Long.valueOf(actor)),List.of(),List.of(),false);
        var parent=parent(conf,task,false);
        if (!manages(conf,actor,parent)) throw new ClientException("无权查看主任务协作材料");
        var people=db.query("""
                SELECT user_id,MAX(member_name) FROM conf_member_role
                WHERE conference_id=? AND member_status='ACTIVE' AND user_id IS NOT NULL
                GROUP BY user_id ORDER BY MAX(member_name),user_id
                """,(r,n)->new Person(r.getLong(1),r.getString(2)),conf);
        var transfers=db.queryForList("""
                SELECT CONCAT(operation_time,' · ',COALESCE(operator_name,operator_id,'系统'),' · ',
                    COALESCE(old_value,'未指派'),' → ',new_value) FROM conf_task_log
                WHERE conference_id=? AND task_id=? AND operation_type='ASSIGN_TASK' ORDER BY id DESC
                """,String.class,conf,task);
        return new Board(entries(conf,task,null),people,transfers,parent.editable());
    }

    @Transactional
    public void change(long conf,long task,String actor,Command command) {
        var parent=parent(conf,task,true);
        members.requireMember(conf,actor);
        if (!parent.editable()) throw new ClientException("会议或任务已关闭，或正在审核");
        boolean manage=manages(conf,actor,parent);
        String action=command.action();
        if (!Set.of("CREATE","TRANSFER","DONE","CANCEL").contains(action)
                || (!manage && !"DONE".equals(action))) throw new ClientException("无权执行该操作");
        String note=Objects.toString(command.note(),"").strip();
        if (note.isEmpty()) throw new ClientException("请填写办理说明");
        String link=Objects.toString(command.material(),"").strip();
        if (!link.isEmpty()) {
            try {
                var uri=URI.create(link);
                if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null)
                    throw new IllegalArgumentException();
            } catch (IllegalArgumentException error) { throw new ClientException("材料须为有效 HTTPS 链接"); }
        }
        var rows=entries(conf,task,null);
        String key=command.key();
        String title=Objects.toString(command.title(),"").strip();
        Long target=command.assignee();
        if ("CREATE".equals(action)) {
            if (command.revision()!=0 || title.isEmpty()) throw new ClientException("请填写子任务标题");
            for (var row:rows) if (row.title().equalsIgnoreCase(title)) throw new ClientException("子任务名称重复");
            key=UUID.randomUUID().toString();
        } else {
            var current=rows.stream().filter(r->r.key().equals(command.key())).findFirst()
                    .orElseThrow(()->new ClientException("找不到子任务"));
            if (!current.open() || current.revision()!=command.revision()) throw new ClientException("记录已变化，请刷新");
            title=current.title();
            if ("DONE".equals(action) && !actor.equals(String.valueOf(current.assignee())))
                throw new ClientException("仅当前协作者可提交结果");
            if ("TRANSFER".equals(action)) {
                if (Objects.equals(current.assignee(),target)) throw new ClientException("请选择新的协作者");
                if (link.isEmpty()) link=current.material();
            } else target=current.assignee();
        }
        if ("CREATE".equals(action) || "TRANSFER".equals(action)) {
            if (target==null || db.queryForList("""
                    SELECT id FROM conf_member_role WHERE conference_id=? AND user_id=? AND member_status='ACTIVE' FOR UPDATE
                    """,Long.class,conf,target).isEmpty()) throw new ClientException("请选择本会议有效成员");
            if (!db.queryForList("""
                    SELECT id FROM conf_task_mail_plan WHERE conference_id=? AND task_id=? AND status IN ('SENDING','SENT') FOR UPDATE
                    """,Long.class,conf,task).isEmpty()) throw new ClientException("邮件发送中或已完成");
        }
        db.update("""
                INSERT INTO conf_task_work(conference_id,task_id,work_key,revision,action,title,assignee,actor,note,material)
                VALUES(?,?,?,?,?,?,?,?,?,?)
                """,conf,task,key,command.revision()+1,action,title,target,Long.valueOf(actor),note,link);
    }
}
