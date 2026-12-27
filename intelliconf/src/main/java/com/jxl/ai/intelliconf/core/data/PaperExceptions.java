package com.jxl.ai.intelliconf.core.data;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
@RequiredArgsConstructor
public class PaperExceptions {
    private final JdbcTemplate db;
    private final ConferenceMemberRoleService members;

    public record Command(@NotBlank @Size(max=80) String number,@NotBlank String kind,
                          @NotNull @Positive Integer version,@NotBlank String action,
                          @Positive Long requestId,@NotBlank @Size(max=500) String basis) {}
    public record Entry(Long id,String kind,int version,String decision,String applicant,String basis,
                        String reviewer,String reviewNote,String closeNote,boolean mayReview) {}

    static boolean enabled(JdbcTemplate db,long id,String feature) {
        return db.queryForObject("""
                SELECT COUNT(*) FROM conf_workflow_profile WHERE conference_id=?
                AND JSON_CONTAINS(settings,JSON_QUOTE(?),'$.features')
                """,Integer.class,id,feature)>0;
    }

    static void resolve(JdbcTemplate db,long id,String number,String kind,String actor) {
        db.update("""
                UPDATE conf_paper_exception SET closed_at=NOW(),closed_by=?,close_note='已补齐'
                WHERE conference_id=? AND paper_no=? AND kind=? AND closed_at IS NULL
                AND decision IN ('PENDING','APPROVED')
                """,actor,id,number,kind);
    }

    static Set<String> approved(JdbcTemplate db,long id,String kind) {
        return new HashSet<>(db.queryForList("""
                SELECT paper_no FROM conf_paper_exception WHERE conference_id=? AND kind=?
                AND decision='APPROVED' AND closed_at IS NULL
                AND batch_version=(SELECT MAX(version) FROM conf_result_batch WHERE conference_id=?)
                """,String.class,id,kind,id));
    }

    static Map<String,List<Entry>> history(JdbcTemplate db,long id,Set<String> roles,String actor,boolean open) {
        boolean reviewer = roles.contains("ORGANIZER") || roles.contains("GENERAL_CHAIR");
        var result = new HashMap<String,List<Entry>>();
        db.query("""
                SELECT paper_no,id,kind,batch_version,decision,applicant,basis,reviewer,review_note,close_note
                FROM conf_paper_exception WHERE conference_id=? ORDER BY id DESC
                """,rs -> {
            String kind=rs.getString(3);
            boolean visible=reviewer || actor.equals(rs.getString(6))
                    || (!"REGISTRATION".equals(kind) && roles.contains("PUBLICATION_CHAIR"));
            result.computeIfAbsent(rs.getString(1),k -> new ArrayList<>()).add(
                    new Entry(rs.getLong(2),kind,rs.getInt(4),rs.getString(5),
                            visible ? rs.getString(6) : null,visible ? rs.getString(7) : null,
                            visible ? rs.getString(8) : null,visible ? rs.getString(9) : null,
                            rs.getString(10)==null ? null : visible ? rs.getString(10) : "已关闭",
                            open && reviewer && !actor.equals(rs.getString(6))));
        },id);
        return result;
    }

    private boolean missing(long id,String number,String kind) {
        if ("REGISTRATION".equals(kind)) {
            return db.queryForObject("""
                    SELECT COUNT(*) FROM conf_registration_paper x JOIN conf_registration r
                    ON r.conference_id=x.conference_id AND r.email=x.email
                    WHERE x.conference_id=? AND x.paper_no=? AND r.state IN ('PAID','WAIVED','FREE')
                    """,Integer.class,id,number)==0;
        }
        return !db.queryForList("""
                SELECT confirmed FROM conf_paper_milestone WHERE conference_id=? AND paper_no=? AND kind=?
                ORDER BY revision DESC LIMIT 1
                """,Boolean.class,id,number,kind).stream().findFirst().orElse(false);
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public void change(Long id,String actor,Command c) {
        if (!Set.of("REGISTRATION","FINAL","RIGHTS","DELIVERY").contains(c.kind()) || c.basis().isBlank())
            throw new ClientException("请选择核对项并填写例外依据");
        if (db.queryForList("""
                SELECT id FROM conferences WHERE id=? AND del_flag=0
                AND COALESCE(current_state,'')<>'ARCHIVED' FOR UPDATE
                """,Long.class,id).isEmpty()) throw new ClientException("会议不存在或已归档");
        var roles=members.getRoleCodes(id,actor);
        boolean owner=roles.contains("ORGANIZER");
        boolean registration="REGISTRATION".equals(c.kind());
        boolean request="REQUEST".equals(c.action());
        if (request) {
            boolean assigned=registration && roles.contains("REGISTRATION_CHAIR") && db.queryForObject("""
                    SELECT COUNT(*) FROM conf_task WHERE conference_id=? AND principal_user_id=?
                    AND task_code='TRACK_AUTHOR_REGISTRATION' AND task_status<>'CANCELLED'
                    """,Integer.class,id,actor)>0;
            if (!owner && !assigned && (registration || !roles.contains("PUBLICATION_CHAIR")))
                throw new ClientException("无权申请此项例外");
        } else if (!owner && !roles.contains("GENERAL_CHAIR")) {
            throw new ClientException("仅组织者或大会主席可审批例外");
        }
        if (!enabled(db,id,"papers") || (!registration && !enabled(db,id,"publication"))
                || ResultBatches.version(db,id)!=c.version() || !ResultBatches.signed(db,id))
            throw new ClientException("请确认方案及最新签收版本后刷新");
        if (db.queryForObject("""
                SELECT COUNT(*) FROM conf_paper WHERE conference_id=? AND paper_no=? AND decision='ACCEPTED'
                """,Integer.class,id,c.number())!=1 || !missing(id,c.number(),c.kind()))
            throw new ClientException("仅可处理当前录用稿仍缺少的项目");
        if (request) {
            if (db.queryForObject("""
                    SELECT COUNT(*) FROM conf_paper_exception WHERE conference_id=? AND paper_no=? AND kind=?
                    AND closed_at IS NULL AND decision IN ('PENDING','APPROVED')
                    """,Integer.class,id,c.number(),c.kind())>0) throw new ClientException("已有待审或已批准的例外");
            db.update("""
                    INSERT INTO conf_paper_exception(conference_id,paper_no,kind,batch_version,applicant,basis)
                    VALUES(?,?,?,?,?,?)
                    """,id,c.number(),c.kind(),c.version(),actor,c.basis().strip());
            return;
        }
        if (c.requestId()==null) throw new ClientException("缺少申请编号");
        int updated;
        if ("REVOKE".equals(c.action())) {
            updated=db.update("""
                    UPDATE conf_paper_exception SET closed_by=?,close_note=?,closed_at=NOW()
                    WHERE id=? AND conference_id=? AND paper_no=? AND kind=? AND batch_version=?
                    AND decision='APPROVED' AND closed_at IS NULL AND applicant<>?
                    """,actor,c.basis().strip(),c.requestId(),id,c.number(),c.kind(),c.version(),actor);
        } else {
            if (!Set.of("APPROVE","REJECT").contains(c.action())) throw new ClientException("审批操作无效");
            updated=db.update("""
                    UPDATE conf_paper_exception SET reviewer=?,review_note=?,reviewed_at=NOW(),decision=?
                    WHERE id=? AND conference_id=? AND paper_no=? AND kind=? AND batch_version=?
                    AND decision='PENDING' AND closed_at IS NULL AND applicant<>?
                    """,actor,c.basis().strip(),"APPROVE".equals(c.action()) ? "APPROVED":"REJECTED",
                    c.requestId(),id,c.number(),c.kind(),c.version(),actor);
        }
        if (updated!=1) throw new ClientException("不能自审或申请已变更，请刷新核对");
    }
}
