package com.jxl.ai.intelliconf.core.review;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ReviewService {
    private final JdbcTemplate db;
    private final ConferenceMemberRoleService members;

    public record Reviewer(long id, String name, String email, String institution, int workload) {}
    public record Assignment(String number, long reviewerId, String name, String state,
                             LocalDate due, String note, String warning) {}
    public record Submission(String number, String title, String decision) {}
    public record Board(List<Submission> papers, List<Reviewer> reviewers, List<Assignment> assignments,
                        boolean organizer, boolean archived) {}
    public record Change(@NotBlank @Size(max=80) String number, @Positive long reviewerId,
                         @NotBlank String state, LocalDate due, @Size(max=2000) String note) {}

    void authorize(long id, String actor, boolean write) {
        if (!members.isOrganizer(id, actor) && !members.hasRole(id, actor, "PROGRAM_CHAIR")
                && !members.hasRole(id, actor, "GENERAL_CHAIR")) throw new ClientException("无本会议评审管理权限");
        var states = db.queryForList("SELECT COALESCE(current_state,'') FROM conferences WHERE id=? AND del_flag=0"
                + (write ? " FOR UPDATE" : ""), String.class, id);
        if (states.isEmpty()) throw new ClientException("会议不存在");
        if (write && "ARCHIVED".equals(states.get(0))) throw new ClientException("已归档会议只可查阅");
    }

    @Transactional(readOnly = true)
    public Board board(long id, String actor) {
        authorize(id, actor, false);
        var papers = db.query("SELECT paper_no,title,decision FROM conf_paper WHERE conference_id=? ORDER BY paper_no",
                (r,i) -> new Submission(r.getString(1),r.getString(2),r.getString(3)), id);
        var reviewers = db.query("""
                SELECT c.id,c.name,c.email,c.institution,
                  (SELECT COUNT(*) FROM conf_paper_review a JOIN conf_paper p
                    ON p.conference_id=a.conference_id AND p.paper_no=a.paper_no
                    WHERE a.conference_id=? AND a.reviewer_id=c.id AND a.state='ASSIGNED' AND p.decision='PENDING')
                FROM conf_contact_pool c WHERE EXISTS (SELECT 1 FROM conf_member m
                    WHERE m.contact_id=c.id AND m.conf_id=? AND m.role='REVIEWER') ORDER BY c.name,c.id
                """, (r,i) -> new Reviewer(r.getLong(1),r.getString(2),r.getString(3),r.getString(4),r.getInt(5)), id,id);
        boolean archived = "ARCHIVED".equals(db.queryForObject("SELECT current_state FROM conferences WHERE id=?",String.class,id));
        return new Board(papers, reviewers, assignments(id), members.isOrganizer(id,actor), archived);
    }

    // Recheck membership and conflicts against the current roster, including after an assignment.
    public List<Assignment> assignments(long id) {
        return db.query("""
                SELECT a.paper_no,a.reviewer_id,c.name,a.state,a.due_date,a.note,
                CASE WHEN NOT EXISTS(SELECT 1 FROM conf_member m WHERE m.conf_id=a.conference_id
                      AND m.contact_id=a.reviewer_id AND m.role='REVIEWER') OR c.id IS NULL THEN '已不在审稿人名册'
                     WHEN EXISTS(SELECT 1 FROM conf_paper_author pa JOIN conf_contact_pool au ON au.id=pa.contact_id
                       WHERE pa.conference_id=a.conference_id AND pa.paper_no=a.paper_no AND
                       (au.id=c.id OR LOWER(TRIM(au.email))=LOWER(TRIM(c.email)) OR
                       (TRIM(c.institution)<>'' AND LOWER(TRIM(au.institution))=LOWER(TRIM(c.institution)))))
                     THEN '作者本人或与作者同单位' ELSE '' END
                FROM conf_paper_review a LEFT JOIN conf_contact_pool c ON c.id=a.reviewer_id
                WHERE a.conference_id=? ORDER BY a.due_date,a.reviewer_id
                """, (r,i) -> new Assignment(r.getString(1),r.getLong(2),r.getString(3),r.getString(4),
                r.getDate(5).toLocalDate(),r.getString(6),r.getString(7)),id);
    }

    String decision(long id, String number) {
        var result = db.queryForList("SELECT decision FROM conf_paper WHERE conference_id=? AND paper_no=? FOR UPDATE",
                String.class,id,number);
        if (result.isEmpty()) throw new ClientException("未找到本会议的论文");
        return result.get(0);
    }

    @Transactional
    public void change(long id, String actor, Change change) {
        authorize(id, actor, true);
        String number = change.number();
        if (!"PENDING".equals(decision(id,number))) throw new ClientException("只可处理待决议稿件");
        String note = Objects.toString(change.note(),"").strip();
        long reviewer = change.reviewerId();
        String next = change.state();
        if ("ASSIGNED".equals(next)) {
            if (change.due() == null || change.due().isBefore(LocalDate.now())) throw new ClientException("请选择今天或之后的截止日");
            if (db.queryForObject("""
                    SELECT COUNT(*) FROM conf_paper_author WHERE conference_id=? AND paper_no=?
                    """,Integer.class,id,number) == 0) throw new ClientException("请先登记作者");
            int created = db.update("""
                    INSERT INTO conf_paper_review(conference_id,paper_no,reviewer_id,state,due_date,note,changed_by)
                    SELECT ?,?,?,?,?,?,? FROM DUAL WHERE NOT EXISTS
                    (SELECT 1 FROM conf_paper_review WHERE conference_id=? AND paper_no=? AND reviewer_id=?)
                    """,id,number,reviewer,next,change.due(),note,actor,id,number,reviewer);
            if (created == 0) throw new ClientException("该审稿人已有记录，请选择其他人");
        } else {
            if (!Set.of("COMPLETED","DECLINED","CONFLICT").contains(next) || note.isBlank()) {
                throw new ClientException("请填写评审意见或退出原因");
            }
            int updated = db.update("""
                    UPDATE conf_paper_review SET state=?,note=?,changed_by=?
                    WHERE conference_id=? AND paper_no=? AND reviewer_id=?
                      AND (state='ASSIGNED' OR (state='COMPLETED' AND ?='CONFLICT'))
                    """,next,note,actor,id,number,reviewer,next);
            if (updated != 1) throw new ClientException("评审状态已变化，请刷新");
        }
        if (Set.of("ASSIGNED","COMPLETED").contains(next)) {
            var row = assignments(id).stream().filter(a -> a.number().equals(number) && a.reviewerId()==reviewer)
                    .findFirst().orElseThrow();
            if (!row.warning().isEmpty()) throw new ClientException(row.warning() + "，请更换审稿人");
        }
        event(id,number,actor,next,"审稿人 #" + reviewer + " " + note);
    }

    void event(long id, String number, String actor, String action, String detail) {
        db.update("INSERT INTO conf_paper_event(conference_id,paper_no,actor,action_code,detail) VALUES(?,?,?,?,?)",
                id,number,actor,action,detail);
    }
}
