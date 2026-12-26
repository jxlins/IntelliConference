package com.jxl.ai.intelliconf.core.data;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
@RequiredArgsConstructor
public class PaperProgress {
    private final JdbcTemplate db;
    private final ConferenceMemberRoleService members;
    private final PaperLedger papers;

    public record Update(@NotBlank @Size(max=80) String number, @NotBlank String kind,
                         @NotNull Boolean confirmed, @NotBlank @Size(max=300) String evidence,
                         @NotNull @PositiveOrZero Integer revision) {}
    public record Mark(boolean confirmed, int revision, String evidence) {}
    public record Registration(String email, String state, boolean checkedIn) {}
    public record Slot(String number, String room, String speaker, String outcome, String presenter,
                       Boolean speakerCheckedIn, Boolean presenterCheckedIn) {}
    public record Row(PaperLedger.Paper paper, boolean covered, List<Registration> registrations,
                      List<Slot> slots, Map<String,Mark> marks,List<PaperExceptions.Entry> exceptions) {}
    public record View(boolean owner, boolean editable, String publication, List<Row> rows,
                       List<ResultBatches.Batch> batches,boolean canSign,boolean canWithdraw,boolean exceptionsEnabled) {}

    private String publication(long id) {
        return db.query("""
                SELECT JSON_CONTAINS(settings,JSON_QUOTE('papers'),'$.features')
                   AND JSON_CONTAINS(settings,JSON_QUOTE('publication'),'$.features')
                FROM conf_workflow_profile WHERE conference_id=?
                """,(rs,n) -> rs.getBoolean(1) ? "ENABLED" : "DISABLED",id)
                .stream().findFirst().orElse("UNKNOWN");
    }

    @Transactional(readOnly=true)
    public View view(Long id,String actor) {
        var list = papers.list(id,actor);
        var roles = members.getRoleCodes(id,actor);
        boolean owner = roles.contains("ORGANIZER");
        boolean publisher = owner || roles.contains("PUBLICATION_CHAIR");
        String mode = publication(id);
        boolean open = Boolean.TRUE.equals(db.queryForObject(
                "SELECT COALESCE(current_state,'')<>'ARCHIVED' FROM conferences WHERE id=?",Boolean.class,id));
        boolean editable = publisher && "ENABLED".equals(mode) && open;

        // Fetch each relation once. Multiple authors must not multiply registrations or slots.
        var covered = new HashSet<String>();
        var registrations = new HashMap<String,List<Registration>>();
        db.query("""
                SELECT x.paper_no,r.email,r.state,r.checked_in_at IS NOT NULL,
                       r.state IN ('PAID','WAIVED','FREE')
                FROM conf_registration_paper x JOIN conf_registration r
                  ON x.conference_id=r.conference_id AND x.email=r.email
                WHERE x.conference_id=? ORDER BY x.paper_no,r.email
                """,rs -> {
            String number = rs.getString(1);
            if (rs.getBoolean(5)) covered.add(number);
            if (owner) registrations.computeIfAbsent(number,k -> new ArrayList<>())
                    .add(new Registration(rs.getString(2),rs.getString(3),rs.getBoolean(4) && rs.getBoolean(5)));
        },id);
        var slots = new HashMap<String,List<Slot>>();
        db.query("""
                SELECT p.paper_no,p.slot_no,p.room,p.speaker,p.outcome,p.presented_by,
                       s.checked_in_at IS NOT NULL AND s.state IN ('PAID','WAIVED','FREE'),
                       a.checked_in_at IS NOT NULL AND a.state IN ('PAID','WAIVED','FREE')
                FROM conf_program p
                LEFT JOIN conf_registration s ON s.conference_id=p.conference_id AND s.email=p.speaker
                LEFT JOIN conf_registration a ON a.conference_id=p.conference_id AND a.email=p.presented_by
                WHERE p.conference_id=? AND p.paper_no<>'' AND p.outcome<>'CANCELLED'
                ORDER BY p.starts_at,p.slot_no
                """,rs -> {
            slots.computeIfAbsent(rs.getString(1),k -> new ArrayList<>()).add(
                    new Slot(rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5),rs.getString(6),
                            owner ? rs.getBoolean(7) : null,owner && !rs.getString(6).isBlank() ? rs.getBoolean(8) : null));
        },id);
        var marks = new HashMap<String,Map<String,Mark>>();
        db.query("""
                SELECT m.paper_no,m.kind,m.confirmed,m.revision,m.evidence
                FROM conf_paper_milestone m WHERE m.conference_id=? AND NOT EXISTS (
                    SELECT 1 FROM conf_paper_milestone n WHERE n.conference_id=m.conference_id
                    AND n.paper_no=m.paper_no AND n.kind=m.kind AND n.revision>m.revision)
                """,rs -> {
            marks.computeIfAbsent(rs.getString(1),k -> new HashMap<>()).put(rs.getString(2),
                    new Mark(rs.getBoolean(3),rs.getInt(4),publisher ? rs.getString(5) : null));
        },id);
        var exceptions = PaperExceptions.history(db,id,roles,actor,open);
        return new View(owner,editable,mode,list.stream().map(p -> new Row(p,covered.contains(p.number()),
                registrations.getOrDefault(p.number(),List.of()),slots.getOrDefault(p.number(),List.of()),
                marks.getOrDefault(p.number(),Map.of()),exceptions.getOrDefault(p.number(),List.of()))).toList(),ResultBatches.history(db,id),
                open && (owner || roles.contains("SECRETARY")),open && (owner || roles.contains("PROGRAM_CHAIR")),
                open && PaperExceptions.enabled(db,id,"papers") && ResultBatches.signed(db,id));
    }

    @Transactional
    public void record(Long id,String actor,Update change) {
        if (!Set.of("FINAL","RIGHTS","DELIVERY").contains(change.kind()) || change.evidence().isBlank())
            throw new ClientException("请选择核对项并填写凭据编号或更正原因");
        var open = db.queryForList("""
                SELECT id FROM conferences WHERE id=? AND del_flag=0
                AND COALESCE(current_state,'')<>'ARCHIVED' FOR UPDATE
                """,Long.class,id);
        var roles = members.getRoleCodes(id,actor);
        if (!roles.contains("ORGANIZER") && !roles.contains("PUBLICATION_CHAIR"))
            throw new ClientException("仅组织者或出版主席可以登记出版进度");
        if (open.isEmpty() || !"ENABLED".equals(publication(id)))
            throw new ClientException("会议已归档或未启用论文出版");
        if (db.queryForObject("""
                SELECT COUNT(*) FROM conf_paper WHERE conference_id=? AND paper_no=? AND decision='ACCEPTED'
                """,Integer.class,id,change.number())!=1) throw new ClientException("仅可登记本会议录用稿");
        var latest = db.query("""
                SELECT confirmed,revision FROM conf_paper_milestone WHERE conference_id=? AND paper_no=? AND kind=?
                ORDER BY revision DESC LIMIT 1 FOR UPDATE
                """,(rs,n) -> new Mark(rs.getBoolean(1),rs.getInt(2),null),id,change.number(),change.kind())
                .stream().findFirst().orElse(new Mark(false,0,null));
        if (latest.revision()!=change.revision() || latest.confirmed()==change.confirmed())
            throw new ClientException("记录已更新或状态重复，请刷新后核对");
        db.update("""
                INSERT INTO conf_paper_milestone(conference_id,paper_no,kind,revision,confirmed,evidence,changed_by)
                VALUES(?,?,?,?,?,?,?)
                """,id,change.number(),change.kind(),latest.revision()+1,change.confirmed(),change.evidence().strip(),actor);
        if (change.confirmed()) PaperExceptions.resolve(db,id,change.number(),change.kind(),actor);
    }
}
