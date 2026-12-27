package com.jxl.ai.intelliconf.core.data;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
@RequiredArgsConstructor
public class DeliveryReview {
    private final JdbcTemplate db;
    private final ConferenceMemberRoleService members;
    private static final Map<String,String> tasks=Map.of(
            "SETTLE_CONFERENCE_FINANCES","FINANCE_CLOSE","PUBLISH_PROCEEDINGS","PUBLICATION",
            "ISSUE_CERTIFICATES","CERTIFICATE","CLOSE_CONFERENCE_PROJECT","DELIVERY");
    private static final Map<String,String> labels=Map.of(
            "FINANCE_CLOSE","财务结算","PUBLICATION","出版交付","CERTIFICATE","证明发放",
            "FIELD_REVIEW","现场遗留","DELIVERY","归档交接");

    public record Check(String kind,String label,int confirmed,int pending,List<String> problems) {}

    @Transactional(readOnly=true)
    public List<Check> list(Long id,String actor) {
        var allowed=DataAccess.forRoles(members.getRoleCodes(id,actor)).operations();
        if (Collections.disjoint(labels.keySet(),allowed) || db.queryForObject(
                "SELECT COUNT(*) FROM conferences WHERE id=? AND del_flag=0",Integer.class,id)==0)
            throw new ClientException("无权核对会后交付");
        return check(id,allowed);
    }

    public String issue(long id,String task) {
        String kind=tasks.get(task);
        if (kind==null) return null;
        var required="DELIVERY".equals(kind) ? labels.keySet() : Set.of(kind);
        return check(id,required).stream().filter(row->!row.problems().isEmpty())
                .map(row->row.label()+" · "+row.problems().get(0)).findFirst().orElse(null);
    }

    private List<Check> check(long id,Set<String> allowed) {
        if (db.queryForObject("SELECT COUNT(*) FROM conf_workflow_profile WHERE conference_id=?",Integer.class,id)==0)
            return List.of();
        var kinds=new ArrayList<String>();
        if (PaperExceptions.enabled(db,id,"certificate") && db.queryForObject("""
                SELECT COUNT(*) FROM conf_task WHERE conference_id=? AND task_code='ISSUE_CERTIFICATES'
                  AND task_status<>'CANCELLED'
                """,Integer.class,id)>0) kinds.add("CERTIFICATE");
        if (PaperExceptions.enabled(db,id,"papers") && PaperExceptions.enabled(db,id,"publication")) kinds.add("PUBLICATION");
        kinds.addAll(List.of("FINANCE_CLOSE","FIELD_REVIEW","DELIVERY"));
        var result=new ArrayList<Check>();
        for (String kind:kinds) {
            if (!allowed.contains(kind)) continue;
            var confirmed=new HashSet<String>();
            var pending=new ArrayList<String>();
            db.query("""
                    SELECT reference_no,state FROM conf_operation WHERE conference_id=? AND kind=? AND state<>'CANCELLED'
                    ORDER BY reference_no
                    """,rs->{
                if ("CONFIRMED".equals(rs.getString(2))) confirmed.add(rs.getString(1));
                else pending.add(rs.getString(1));
            },id,kind);
            var issues=new ArrayList<String>();
            if ("FIELD_REVIEW".equals(kind)) {
                var events=db.queryForList("""
                        SELECT id FROM conf_onsite_event WHERE conference_id=? AND state IN ('OPEN','HANDLING','PENDING')
                        ORDER BY id
                        """,Long.class,id);
                for (Long event:events) if (!confirmed.contains("FIELD-"+event))
                    issues.add("事件 #"+event+" 待处理或补录 FIELD-"+event);
            } else if (confirmed.isEmpty()) issues.add("缺少已确认回执");
            if (!pending.isEmpty()) issues.add("仍有待办记录 "+String.join("、",pending));
            if ("PUBLICATION".equals(kind)) {
                var approved=PaperExceptions.approved(db,id,"DELIVERY");
                var missing=db.queryForList("""
                        SELECT p.paper_no FROM conf_paper p WHERE p.conference_id=? AND p.decision='ACCEPTED'
                        AND COALESCE((SELECT m.confirmed FROM conf_paper_milestone m
                          WHERE m.conference_id=p.conference_id AND m.paper_no=p.paper_no AND m.kind='DELIVERY'
                          ORDER BY m.revision DESC LIMIT 1),0)=0 ORDER BY p.paper_no
                        """,String.class,id).stream().filter(number->!approved.contains(number)).toList();
                if (!missing.isEmpty()) issues.add("待逐稿核对 "+String.join("、",missing));
            }
            if ("FINANCE_CLOSE".equals(kind)) {
                int open=db.queryForObject("""
                        SELECT COUNT(*) FROM conf_operation WHERE conference_id=? AND kind IN ('BUDGET','EXPENSE','SPONSOR')
                        AND state='OPEN'
                        """,Integer.class,id);
                if (open>0) issues.add("尚有 "+open+" 条预算、支出或赞助待处理");
            }
            if ("DELIVERY".equals(kind) || "CERTIFICATE".equals(kind) || "PUBLICATION".equals(kind)) {
                int reports=db.queryForObject("SELECT COUNT(*) FROM conf_program WHERE conference_id=? AND outcome='PLANNED'",Integer.class,id);
                if (reports>0) issues.add("尚有 "+reports+" 场报告未确认");
            }
            result.add(new Check(kind,labels.get(kind),confirmed.size(),pending.size(),issues));
        }
        return result;
    }
}
