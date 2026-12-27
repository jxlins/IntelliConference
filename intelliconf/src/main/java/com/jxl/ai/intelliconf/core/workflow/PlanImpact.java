package com.jxl.ai.intelliconf.core.workflow;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.*;
import java.util.stream.Collectors;

/** A read-only comparison against the proposed plan. All identifiers are conference scoped. */
public record PlanImpact(List<String> slots,List<String> shifts,List<String> reviews,List<String> collaboration,
                         List<String> sending,List<String> mailReview,List<String> reassign,List<String> changedDates,
                         int expiredExceptions,int withdrawnTasks) {
    public boolean blocked() {
        return !slots.isEmpty() || !shifts.isEmpty() || !reviews.isEmpty() || !collaboration.isEmpty() || !sending.isEmpty();
    }

    static PlanImpact inspect(JdbcTemplate db,long id,OrganizerPlan plan) {
        var start=plan.dates.get("start");
        var end=plan.dates.get("end");
        var slots=db.queryForList("""
                SELECT slot_no FROM conf_program WHERE conference_id=? AND outcome<>'CANCELLED'
                  AND (starts_at<? OR ends_at>?) ORDER BY slot_no
                """,String.class,id,start,end);
        var shifts=db.queryForList("""
                SELECT CAST(id AS CHAR) FROM conf_onsite_shift WHERE conference_id=? AND revoked_at IS NULL
                  AND ends_at>NOW() AND (starts_at<? OR ends_at>?) ORDER BY id
                """,String.class,id,start,end);
        var proposed=plan.items.stream().collect(Collectors.toMap(OrganizerPlan.Item::code,i->i));
        var reviews=new ArrayList<String>();
        var collaboration=new ArrayList<String>();
        var mail=new ArrayList<String>();
        var reassign=new ArrayList<String>();
        var changed=new ArrayList<String>();
        var removed=new ArrayList<String>();
        db.query("""
                SELECT t.task_code,t.task_name,t.task_status,t.planned_start_time,t.planned_end_time,
                       t.principal_user_id IS NOT NULL AND NOT EXISTS (
                           SELECT 1 FROM conf_member_role r WHERE r.conference_id=t.conference_id
                           AND r.user_id=t.principal_user_id AND r.member_status='ACTIVE' AND r.role_code=t.principal_role
                       ) AS inactive,
                       EXISTS (SELECT 1 FROM conf_task_work w WHERE w.conference_id=t.conference_id AND w.task_id=t.id
                           AND w.action IN ('CREATE','TRANSFER') AND NOT EXISTS (
                           SELECT 1 FROM conf_task_work n WHERE n.conference_id=w.conference_id AND n.task_id=w.task_id
                           AND n.work_key=w.work_key AND n.revision>w.revision)) AS open_work,
                       EXISTS (SELECT 1 FROM conf_task_mail_plan m WHERE m.conference_id=t.conference_id
                           AND m.task_id=t.id AND m.status IN ('APPROVED','PARTIAL','UNCERTAIN','PENDING_REVIEW')) AS mail
                FROM conf_task t WHERE t.conference_id=? AND t.task_status NOT IN ('CANCELLED','COMPLETED')
                ORDER BY t.id
                """,rs->{
            String name=rs.getString(2);
            var next=proposed.get(rs.getString(1));
            boolean pending="PENDING_REVIEW".equals(rs.getString(3));
            if (next==null) {
                removed.add(name);
                if (pending) reviews.add(name);
                if (rs.getBoolean(7)) collaboration.add(name);
                if (rs.getBoolean(8)) mail.add(name);
            } else {
                if (rs.getBoolean(6)) reassign.add(name);
                if (!pending && (!next.start().equals(rs.getTimestamp(4)) || !next.end().equals(rs.getTimestamp(5)))) {
                    changed.add(name);
                    if (rs.getBoolean(8)) mail.add(name);
                }
            }
        },id);
        var sending=db.queryForList("""
                SELECT CAST(task_id AS CHAR) FROM conf_task_mail_plan
                WHERE conference_id=? AND status='SENDING' ORDER BY task_id
                """,String.class,id);
        int exceptions=db.queryForObject("""
                SELECT COUNT(*) FROM conf_paper_exception WHERE conference_id=? AND closed_at IS NULL
                AND decision IN ('APPROVED','PENDING') AND (?=0 OR (?=0 AND kind<>'REGISTRATION'))
                """,Integer.class,id,plan.settings.has("papers"),plan.settings.has("publication"));
        return new PlanImpact(slots,shifts,reviews,collaboration,sending,mail,reassign,changed,exceptions,removed.size());
    }
}
