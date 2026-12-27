package com.jxl.ai.intelliconf.core.workflow;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.dao.entity.ConfTaskDO;
import com.jxl.ai.intelliconf.dao.mapper.ConfTaskMapper;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ReviewFlow {
    private final JdbcTemplate db;
    private final ConferenceMemberRoleService members;
    private final ConfTaskMapper tasks;

    public record Person(long id,String name) {}
    public record Version(int revision,String description,String material,String state,Long reviewer,String note,String created) {}
    public record Delivery(long source,String name,int revision,String description,String material,String receivedAt) {}
    public record Receipt(String target,int revision,long receiver,String receivedAt) {}
    public record Board(Long designated,List<Person> candidates,List<Version> history,List<Delivery> incoming,
                        List<Receipt> receipts) {}

    public Map<Long,Long> assignments(long conference) {
        var result=new HashMap<Long,Long>();
        db.query("SELECT task_id,reviewer_id FROM conf_task_review WHERE conference_id=? AND revision=0 AND reviewer_id IS NOT NULL",
                rs -> { result.put(rs.getLong(1),rs.getLong(2)); },conference);
        return result;
    }

    public int revision(long conference,long task) {
        return db.queryForObject("SELECT COALESCE(MAX(revision),0) FROM conf_task_review WHERE conference_id=? AND task_id=?",
                Integer.class,conference,task);
    }

    private ConfTaskDO task(long conference,long id,String actor,boolean write) {
        var row=tasks.selectOne(Wrappers.lambdaQuery(ConfTaskDO.class).eq(ConfTaskDO::getConferenceId,conference)
                .eq(ConfTaskDO::getId,id).last(write ? "FOR UPDATE" : ""));
        members.requireMember(conference,actor);
        if (row==null || (write && tasks.toolConferenceOpen(conference)!=1)) throw new ClientException("任务不存在或会议已归档");
        return row;
    }

    @Transactional
    public void designate(long conference,long id,String actor,Long reviewer) {
        var row=task(conference,id,actor,true);
        members.requireStaffManager(conference,actor);
        if (!TaskGate.needsReview(row) || !Set.of("NOT_STARTED","IN_PROGRESS","REJECTED","PENDING_REVIEW").contains(row.getTaskStatus()))
            throw new ClientException("当前任务不可指定审核人");
        if (reviewer!=null) {
            if (reviewer.equals(row.getCompletedBy()) && "PENDING_REVIEW".equals(row.getTaskStatus()))
                throw new ClientException("提交人不能自审");
            if (db.queryForList("SELECT id FROM conf_member_role WHERE conference_id=? AND user_id=? AND member_status='ACTIVE' FOR UPDATE",
                    Long.class,conference,reviewer).isEmpty()) throw new ClientException("请选择本会议有效成员");
        }
        db.update("""
                INSERT INTO conf_task_review(conference_id,task_id,revision,state,reviewer_id,submitter_id)
                VALUES(?,?,0,'ROUTE',?,?) ON DUPLICATE KEY UPDATE reviewer_id=?,submitter_id=?,created_at=NOW()
                """,conference,id,reviewer,Long.valueOf(actor),reviewer,Long.valueOf(actor));
    }

    // The workflow holds the parent row lock throughout submission and decision.
    public void submit(ConfTaskDO row,Long actor,String description,String material) {
        long conf=row.getConferenceId(), id=row.getId();
        Long selected=tasks.designatedReviewer(conf,id);
        if (actor==null || actor.equals(selected)) throw new ClientException("请先由管理人员更换审核人，提交人不能自审");
        if (selected!=null && !members.isConferenceMember(conf,selected.toString()))
            throw new ClientException("原审核人已离岗，请重新指定");
        insert(conf,id,revision(conf,id)+1,actor,description,material);
    }

    private void insert(long conf,long task,int version,Long actor,String description,String material) {
        db.update("""
                INSERT INTO conf_task_review(conference_id,task_id,revision,submitter_id,description,material,state)
                VALUES(?,?,?,?,?,?,'PENDING')
                """,conf,task,version,actor,description,material);
    }

    public void decide(ConfTaskDO row,Long actor,int expected,boolean approved,String note) {
        long conf=row.getConferenceId(), id=row.getId();
        if (revision(conf,id)!=expected) throw new ClientException("提交版本已变化，请重新打开任务核对");
        if (expected==0) {
            // Legacy pending tasks have no snapshot yet.
            expected=1;
            insert(conf,id,expected,row.getCompletedBy(),row.getCompletionDesc(),row.getCompletionUrl());
        }
        if (db.update("""
                UPDATE conf_task_review SET state=?,reviewer_id=?,decision_note=?,decided_at=NOW()
                WHERE conference_id=? AND task_id=? AND revision=? AND state='PENDING'
                """,approved ? "APPROVED" : "RETURNED",actor,note,conf,id,expected)!=1)
            throw new ClientException("审核已处理，请刷新");
    }

    private List<Delivery> incoming(ConfTaskDO target,long receiver) {
        long conf=target.getConferenceId(), id=target.getId();
        if (tasks.outstandingDependencies(conf,id)>0 || "CANCELLED".equals(target.getTaskStatus())) return List.of();
        String previous=TaskGate.prerequisite(target.getTaskCode());
        if (previous!=null && db.queryForObject("""
                SELECT COUNT(*) FROM conf_task WHERE conference_id=? AND task_code=? AND task_status='COMPLETED'
                """,Integer.class,conf,previous)==0) return List.of();
        return db.query("""
                SELECT t.id,t.task_name,v.revision,v.description,v.material,r.received_at
                FROM conf_task t JOIN conf_task_review v ON v.conference_id=t.conference_id AND v.task_id=t.id
                LEFT JOIN conf_task_receipt r ON r.conference_id=v.conference_id AND r.source_id=t.id
                    AND r.revision=v.revision AND r.target_id=? AND r.receiver_id=?
                WHERE t.conference_id=? AND t.task_status='COMPLETED' AND v.state='APPROVED'
                    AND (t.task_code=? OR EXISTS (SELECT 1 FROM conf_task_dep d WHERE d.conference_id=t.conference_id
                      AND d.from_task_id=t.id AND d.to_task_id=? AND d.dep_type='FINISH_TO_START' AND d.is_required=1))
                ORDER BY t.id
                """,(rs,n)->new Delivery(rs.getLong(1),rs.getString(2),rs.getInt(3),rs.getString(4),
                rs.getString(5),rs.getString(6)),id,receiver,conf,previous,id);
    }

    @Transactional(readOnly=true)
    public Board board(long conf,long id,String actor) {
        var row=task(conf,id,actor,false);
        Long selected=tasks.designatedReviewer(conf,id);
        boolean manager=members.canManageStaff(conf,actor);
        boolean lead=members.currentLead(conf,actor,row.getPrincipalUserId(),row.getPrincipalRole());
        boolean reviewer="PENDING_REVIEW".equals(row.getTaskStatus()) && (selected==null
                ? members.hasRole(conf,actor,"GENERAL_CHAIR") : selected.toString().equals(actor));
        if (!manager && !lead && !reviewer) throw new ClientException("无权查看交接材料");
        List<Person> people=manager && TaskGate.needsReview(row) ? db.query("""
                SELECT user_id,MAX(member_name) FROM conf_member_role WHERE conference_id=? AND member_status='ACTIVE'
                GROUP BY user_id ORDER BY MAX(member_name),user_id
                """,(r,n)->new Person(r.getLong(1),r.getString(2)),conf) : List.of();
        var history=db.query("""
                SELECT revision,description,material,state,reviewer_id,decision_note,created_at FROM conf_task_review
                WHERE conference_id=? AND task_id=? AND revision>0 ORDER BY revision DESC
                """,(r,n)->new Version(r.getInt(1),r.getString(2),r.getString(3),r.getString(4),
                r.getObject(5,Long.class),r.getString(6),r.getString(7)),conf,id);
        List<Receipt> receipts=manager || lead ? db.query("""
                SELECT t.task_name,r.revision,r.receiver_id,r.received_at FROM conf_task_receipt r
                JOIN conf_task t ON t.conference_id=r.conference_id AND t.id=r.target_id
                WHERE r.conference_id=? AND r.source_id=? ORDER BY r.received_at DESC
                """,(r,n)->new Receipt(r.getString(1),r.getInt(2),r.getLong(3),r.getString(4)),conf,id) : List.of();
        return new Board(selected,people,history,lead ? incoming(row,Long.parseLong(actor)) : List.of(),receipts);
    }

    @Transactional
    public void receive(long conf,long id,String actor,long source,int revision) {
        var row=task(conf,id,actor,true);
        if (!members.currentLead(conf,actor,row.getPrincipalUserId(),row.getPrincipalRole())
                || !Set.of("NOT_STARTED","IN_PROGRESS","REJECTED").contains(row.getTaskStatus()))
            throw new ClientException("仅当前下游负责人可签收未结束任务的成果");
        var delivery=incoming(row,Long.parseLong(actor)).stream()
                .filter(d -> d.source()==source && d.revision()==revision).findFirst()
                .orElseThrow(()->new ClientException("依赖尚未满足或版本不可用"));
        if (delivery.receivedAt()!=null) throw new ClientException("已签收");
        try {
            db.update("INSERT INTO conf_task_receipt(conference_id,target_id,source_id,revision,receiver_id) VALUES(?,?,?,?,?)",
                    conf,id,source,revision,Long.valueOf(actor));
        } catch (DuplicateKeyException ex) { throw new ClientException("已签收"); }
    }
}
