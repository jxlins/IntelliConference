package com.jxl.ai.intelliconf.core.data;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ResultBatches {
    private final JdbcTemplate db;
    private final ConferenceMemberRoleService members;
    private final Operations operations;
    private static final ObjectMapper JSON = new ObjectMapper();

    public record Sign(@NotNull @PositiveOrZero Integer version, @NotBlank @Size(max=100) String reference,
                       @NotBlank @Size(max=1500) String memo) {}
    public record Impact(int version,List<String> slots,int registrations,int actualReports,int exceptions,
                         int publicationReceipts,boolean delivered) {}
    public record Withdraw(@NotNull @PositiveOrZero Integer version, @NotBlank @Size(max=80) String number,
                           @NotBlank @Size(max=180) String reason,Impact expectedImpact) {
        public Withdraw(int version,String number,String reason) { this(version,number,reason,null); }
    }
    public record Delta(String number,String previous,String decision) {}
    public record Batch(int version,String source,String actor,String time,int total,int accepted,int pending,
                        List<Delta> changes,String receipt,String signedBy,String signedAt) {}

    static List<Batch> history(JdbcTemplate db,long id) {
        return db.query("""
                SELECT version,source_label,changed_by,changed_at,total_count,accepted_count,pending_count,
                       changes,receipt_ref,signed_by,signed_at
                FROM conf_result_batch WHERE conference_id=? ORDER BY version DESC
                """,(rs,n) -> {
            try {
                return new Batch(rs.getInt(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getInt(5),
                        rs.getInt(6),rs.getInt(7),JSON.readValue(rs.getString(8),new TypeReference<List<Delta>>() {}),
                        rs.getString(9),rs.getString(10),rs.getString(11));
            } catch (JsonProcessingException ex) { throw new IllegalStateException("批次变更明细无效",ex); }
        },id);
    }

    static int version(JdbcTemplate db,long id) {
        return db.queryForObject("SELECT COALESCE(MAX(version),0) FROM conf_result_batch WHERE conference_id=?",Integer.class,id);
    }

    // Import, signature and withdrawal share the conference write lock.
    static void append(JdbcTemplate db,long id,String actor,String source,List<Delta> changes) {
        if (changes.isEmpty()) return;
        db.update("""
                UPDATE conf_operation SET state='OPEN',revision=revision+1,changed_by=?
                WHERE conference_id=? AND kind='PUBLICATION' AND state='CONFIRMED'
                """,actor,id);
        db.update("""
                UPDATE conf_paper_exception SET closed_at=NOW(),closed_by=?,close_note='名单版本已更新'
                WHERE conference_id=? AND closed_at IS NULL AND decision IN ('PENDING','APPROVED')
                """,actor,id);
        try {
            db.update("""
                    INSERT INTO conf_result_batch(conference_id,version,source_label,changed_by,changes,
                        total_count,accepted_count,pending_count)
                    SELECT ?,?,?,?,?,COUNT(*),COALESCE(SUM(decision='ACCEPTED'),0),COALESCE(SUM(decision='PENDING'),0)
                    FROM conf_paper WHERE conference_id=?
                    """,id,version(db,id)+1,source,actor,JSON.writeValueAsString(changes),id);
        } catch (JsonProcessingException ex) { throw new IllegalStateException("批次记录失败",ex); }
    }

    static void baseline(JdbcTemplate db,long id,String actor) {
        if (version(db,id)!=0) return;
        var existing = db.query("SELECT paper_no,decision FROM conf_paper WHERE conference_id=? ORDER BY paper_no",
                (rs,n) -> new Delta(rs.getString(1),null,rs.getString(2)),id);
        append(db,id,actor,"升级前名单",existing);
    }

    static boolean signed(JdbcTemplate db,long id) {
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM conf_result_batch b JOIN conf_operation o
                    ON b.conference_id=o.conference_id AND b.receipt_ref=o.reference_no
                    WHERE b.conference_id=? AND b.version=(SELECT MAX(version) FROM conf_result_batch WHERE conference_id=?)
                    AND o.kind='RESULT' AND o.state='CONFIRMED' AND o.revision=1)
                """,Boolean.class,id,id));
    }

    private void lock(long id,int expected) {
        if (db.queryForList("""
                SELECT id FROM conferences WHERE id=? AND del_flag=0
                AND COALESCE(current_state,'')<>'ARCHIVED' FOR UPDATE
                """,Long.class,id).isEmpty()) throw new ClientException("会议不存在或已归档");
        if (expected!=version(db,id)) throw new ClientException("名单版本已变化，请刷新核对");
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public void sign(Long id,String actor,Sign input) {
        lock(id,input.version());
        if (!DataAccess.forRoles(members.getRoleCodes(id,actor)).operations().contains("RESULT"))
            throw new ClientException("仅秘书或组织者可签收名单");
        var count = db.queryForObject("""
                SELECT COUNT(*) FROM conf_paper WHERE conference_id=? AND decision='PENDING'
                """,Integer.class,id);
        if (count>0) throw new ClientException("仍有未决稿，暂不能签收");
        baseline(db,id,actor);
        int current = version(db,id);
        if (current==0 || signed(db,id)) throw new ClientException("名单为空或本版已签收");
        String ref = input.reference().strip();
        operations.save(id,actor,new Operations.Entry("RESULT",ref,"外部评审结果 · 第 "+current+" 版",
                "CONFIRMED","","",null,null,"CNY",BigDecimal.ZERO,input.memo(),0));
        if (db.update("""
                UPDATE conf_result_batch SET receipt_ref=?,signed_by=?,signed_at=NOW()
                WHERE conference_id=? AND version=? AND receipt_ref IS NULL
                """,ref,actor,id,current)!=1) throw new ClientException("本版已签收，请刷新");
    }

    @Transactional(readOnly=true)
    public Impact impact(Long id,String actor,String number) {
        var roles = members.getRoleCodes(id,actor);
        if (!roles.contains("ORGANIZER") && !roles.contains("PROGRAM_CHAIR"))
            throw new ClientException("仅组织者或程序主席可办理撤稿");
        if (db.queryForObject("""
                SELECT COUNT(*) FROM conf_paper p JOIN conferences c ON c.id=p.conference_id
                WHERE p.conference_id=? AND p.paper_no=? AND p.decision='ACCEPTED' AND c.del_flag=0
                AND COALESCE(c.current_state,'')<>'ARCHIVED'
                """,Integer.class,id,number)!=1) throw new ClientException("仅可撤回本会议已录用稿件");
        return new Impact(version(db,id),db.queryForList("""
                SELECT slot_no FROM conf_program WHERE conference_id=? AND paper_no=? AND outcome='PLANNED' ORDER BY slot_no
                """,String.class,id,number),
                db.queryForObject("SELECT COUNT(*) FROM conf_registration_paper WHERE conference_id=? AND paper_no=?",Integer.class,id,number),
                db.queryForObject("SELECT COUNT(*) FROM conf_program WHERE conference_id=? AND paper_no=? AND outcome IN ('PRESENTED','ABSENT','SUBSTITUTE')",Integer.class,id,number),
                db.queryForObject("SELECT COUNT(*) FROM conf_paper_exception WHERE conference_id=? AND closed_at IS NULL AND decision IN ('PENDING','APPROVED')",Integer.class,id),
                db.queryForObject("SELECT COUNT(*) FROM conf_operation WHERE conference_id=? AND kind='PUBLICATION' AND state='CONFIRMED'",Integer.class,id),
                db.queryForList("""
                        SELECT confirmed FROM conf_paper_milestone WHERE conference_id=? AND paper_no=?
                        AND kind='DELIVERY' ORDER BY revision DESC LIMIT 1
                        """,Boolean.class,id,number).stream().findFirst().orElse(false));
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public void withdraw(Long id,String actor,Withdraw input) {
        lock(id,input.version());
        String number=input.number().strip();
        if (input.reason().isBlank()) throw new ClientException("请填写撤稿依据");
        var impact=impact(id,actor,number);
        if (input.expectedImpact()!=null && !impact.equals(input.expectedImpact()))
            throw new ClientException("关联记录已变化，请重新核对撤稿影响");
        baseline(db,id,actor);
        if (db.update("""
                UPDATE conf_paper SET decision='WITHDRAWN' WHERE conference_id=? AND paper_no=? AND decision='ACCEPTED'
                """,id,number)!=1) throw new ClientException("仅可撤回本会议已录用稿件");
        // Retain payment and check-in facts. Invalidate stale edits without affecting other papers.
        db.update("""
                UPDATE conf_registration r JOIN conf_registration_paper x
                ON r.conference_id=x.conference_id AND r.email=x.email
                SET r.revision=r.revision+1,r.changed_by=? WHERE x.conference_id=? AND x.paper_no=?
                """,actor,id,number);
        db.update("DELETE FROM conf_registration_paper WHERE conference_id=? AND paper_no=?",id,number);
        var slots = db.queryForList("""
                SELECT slot_no FROM conf_program WHERE conference_id=? AND paper_no=? AND outcome='PLANNED' FOR UPDATE
                """,String.class,id,number);
        for (String slot:slots) {
            db.update("""
                    INSERT INTO conf_program_change(conference_id,slot_no,revision,summary,recipients,changed_by)
                    SELECT conference_id,slot_no,revision+1,CONCAT(title,' · 撤稿取消场次'),
                        CONCAT_WS(CHAR(10),speaker,chair,NULLIF(audience,'')),?
                    FROM conf_program WHERE conference_id=? AND slot_no=?
                    """,actor,id,slot);
            db.update("""
                    UPDATE conf_program SET outcome='CANCELLED',revision=revision+1,memo='撤稿取消',changed_by=?
                    WHERE conference_id=? AND slot_no=?
                    """,actor,id,slot);
        }
        append(db,id,actor,"撤稿 · "+input.reason().strip(),List.of(new Delta(number,"ACCEPTED","WITHDRAWN")));
    }
}
