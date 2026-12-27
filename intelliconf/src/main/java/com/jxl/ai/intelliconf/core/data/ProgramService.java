package com.jxl.ai.intelliconf.core.data;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ProgramService {
    private final JdbcTemplate db;
    private final ConferenceMemberRoleService members;
    private final ProgramReadiness readiness;

    public record Presenter(@NotBlank @Size(max=80) String number,@NotBlank @Email @Size(max=150) String email,
                            @NotBlank @Size(max=300) String evidence,@PositiveOrZero int revision) {}

    public record Slot(@NotBlank @Size(max=64) String number, @NotBlank @Size(max=255) String title,
                       @NotBlank @Size(max=160) String room, @NotBlank @Email @Size(max=150) String speaker,
                       @NotBlank @Email @Size(max=150) String chair, @NotNull @Size(max=80) String paper,
                       @NotNull LocalDateTime start, @NotNull LocalDateTime end,
                       @NotNull @Size(max=150) List<@NotBlank @Email @Size(max=150) String> audience,
                       @NotBlank String outcome,@NotNull @Email @Size(max=150) String presenter,
                       @NotNull @Size(max=500) String memo,@PositiveOrZero int revision) {}
    public record Change(String number,int revision,String summary,List<String> recipients) {}
    public record Agenda(String zone,boolean archived,List<Slot> slots,List<Change> changes,List<String> attendance,
                         List<String> withdrawnSlots,ProgramReadiness.Checks checks) {}
    private record Meeting(ZoneId zone,boolean archived,Instant opening,Instant closing,DataAccess access) {}

    private Meeting conference(long id,String user,boolean write) {
        var access = DataAccess.forRoles(members.getRoleCodes(id,user));
        if (write ? !access.programWrite() : !access.programRead()) throw new ClientException("无权操作会议议程");
        var rows=db.query("""
                SELECT c.current_state,c.conference_start_date,c.conference_end_date,
                       COALESCE(JSON_UNQUOTE(JSON_EXTRACT(p.settings,'$.zone')),'Asia/Shanghai')
                FROM conferences c LEFT JOIN conf_workflow_profile p ON p.conference_id=c.id
                WHERE c.id=? AND c.del_flag=0 AND c.conference_start_date IS NOT NULL AND c.conference_end_date IS NOT NULL
                """ + (write ? " FOR UPDATE" : ""), (rs,n) -> new Meeting(ZoneId.of(rs.getString(4)),
                "ARCHIVED".equals(rs.getString(1)),rs.getTimestamp(2).toInstant(),rs.getTimestamp(3).toInstant(),access),id);
        if (rows.isEmpty()) throw new ClientException("请先确认会议日期");
        if (write && rows.get(0).archived()) throw new ClientException("归档会议只可查阅");
        return rows.get(0);
    }

    private List<String> split(String text) {
        return text.isBlank() ? List.of() : text.lines().toList();
    }

    private List<Slot> slots(long id,ZoneId zone) {
        return db.query("""
                SELECT slot_no,title,room,speaker,chair,paper_no,starts_at,ends_at,audience,outcome,presented_by,memo,revision
                FROM conf_program WHERE conference_id=? ORDER BY starts_at,room,slot_no
                """,(r,n) -> new Slot(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),
                r.getString(6),LocalDateTime.ofInstant(r.getTimestamp(7).toInstant(),zone),
                LocalDateTime.ofInstant(r.getTimestamp(8).toInstant(),zone),split(r.getString(9)),r.getString(10),
                r.getString(11),r.getString(12),r.getInt(13)),id);
    }

    @Transactional(readOnly=true)
    public Agenda get(long id,String user) {
        var meeting=conference(id,user,false);
        var schedule = slots(id,meeting.zone());
        if (!meeting.access().programWrite()) {
            schedule = schedule.stream().map(s -> new Slot(s.number(),s.title(),s.room(),s.speaker(),s.chair(),
                    s.paper(),s.start(),s.end(),List.of(),s.outcome(),s.presenter(),"",s.revision())).toList();
        }
        var withdrawn=db.queryForList("""
                SELECT p.slot_no FROM conf_program p JOIN conf_paper a
                ON p.conference_id=a.conference_id AND p.paper_no=a.paper_no
                WHERE p.conference_id=? AND a.decision='WITHDRAWN'
                """,String.class,id);
        var checks=readiness.inspect(id,meeting.access().paperRead(),meeting.access().programWrite());
        if (!meeting.access().owner()) {
            return new Agenda(meeting.zone().getId(),meeting.archived(),schedule,List.of(),List.of(),withdrawn,checks);
        }
        var changes=db.query("""
                SELECT slot_no,revision,summary,recipients FROM conf_program_change
                WHERE conference_id=? ORDER BY changed_at DESC,revision DESC
                """,(r,n)-> new Change(r.getString(1),r.getInt(2),r.getString(3),split(r.getString(4))),id);
        var attendance=db.queryForList("""
                SELECT email FROM conf_registration WHERE conference_id=? AND checked_in_at IS NOT NULL
                AND state IN ('PAID','FREE','WAIVED') ORDER BY email
                """,String.class,id);
        return new Agenda(meeting.zone().getId(),meeting.archived(),schedule,changes,attendance,withdrawn,checks);
    }

    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public void confirm(long id,String actor,Presenter entry) {
        conference(id,actor,true);
        if (!PaperExceptions.enabled(db,id,"papers") || !ResultBatches.signed(db,id))
            throw new ClientException("请先签收最新录用名单");
        if (entry.evidence().isBlank() || db.queryForObject("""
                SELECT COUNT(*) FROM conf_paper WHERE conference_id=? AND paper_no=? AND decision='ACCEPTED'
                """,Integer.class,id,entry.number())!=1)
            throw new ClientException("请核对本会录用稿号并填写确认依据");
        int revision=db.queryForObject("""
                SELECT COALESCE(MAX(revision),0) FROM conf_paper_presenter WHERE conference_id=? AND paper_no=?
                """,Integer.class,id,entry.number());
        if (revision!=entry.revision()) throw new ClientException("报告人已更新，请刷新核对");
        db.update("""
                INSERT INTO conf_paper_presenter(conference_id,paper_no,revision,email,evidence,changed_by)
                VALUES(?,?,?,?,?,?)
                """,id,entry.number(),revision+1,entry.email().strip().toLowerCase(Locale.ROOT),entry.evidence().strip(),actor);
    }

    private Instant instant(LocalDateTime local,ZoneId zone) {
        if (zone.getRules().getValidOffsets(local).size()!=1) throw new ClientException("请避开夏令时重复或跳过的时间");
        return local.atZone(zone).toInstant();
    }

    private Set<String> participants(Slot slot) {
        var result=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        result.add(slot.speaker());
        result.add(slot.chair());
        if (!slot.presenter().isBlank()) result.add(slot.presenter());
        return result;
    }

    private Set<String> recipients(Slot slot) {
        var result=participants(slot);
        result.addAll(slot.audience());
        return result;
    }

    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public void save(long id,String user,Slot input) {
        var meeting=conference(id,user,true);
        var from=instant(input.start(),meeting.zone());
        var until=instant(input.end(),meeting.zone());
        if (from.isBefore(meeting.opening()) || until.isAfter(meeting.closing()) || !until.isAfter(from)) {
            throw new ClientException("场次必须在会期内，结束须晚于开始");
        }
        if (!Set.of("PLANNED","PRESENTED","SUBSTITUTE","ABSENT","CANCELLED").contains(input.outcome()))
            throw new ClientException("场次状态无效");
        boolean actual = !Set.of("PLANNED","CANCELLED").contains(input.outcome());
        if (actual && from.isAfter(Instant.now())) throw new ClientException("场次尚未开始，不能确认报告结果");
        if (!"PLANNED".equals(input.outcome()) && input.memo().isBlank()) throw new ClientException("请填写主持人确认记录或取消原因");
        String presenter=switch(input.outcome()) {
            case "PRESENTED" -> input.speaker();
            case "SUBSTITUTE" -> input.presenter();
            default -> "";
        };
        if ("SUBSTITUTE".equals(input.outcome()) && (presenter.isBlank() || presenter.equalsIgnoreCase(input.speaker())))
            throw new ClientException("请填写实际代讲人的邮箱");
        var row=new Slot(input.number().strip(),input.title().strip(),input.room().strip(),input.speaker(),input.chair(),
                input.paper().strip(),input.start(),input.end(),input.audience(),input.outcome(),presenter,input.memo(),input.revision());
        if (!row.paper().isEmpty() && !"CANCELLED".equals(row.outcome()) && db.queryForObject("""
                SELECT COUNT(*) FROM conf_paper WHERE conference_id=? AND paper_no=? AND decision='ACCEPTED'
                """,Integer.class,id,row.paper())==0) throw new ClientException("请使用本会议已录用论文编号");
        var schedule=slots(id,meeting.zone());
        Slot previous=null;
        for (var other:schedule) {
            if (other.number().equalsIgnoreCase(row.number())) { previous=other; continue; }
            if ("CANCELLED".equals(row.outcome()) || "CANCELLED".equals(other.outcome())) continue;
            if (!row.paper().isEmpty() && other.paper().equals(row.paper())) throw new ClientException("本稿件已经安排至 "+other.number());
            if (other.end().isAfter(row.start()) && row.end().isAfter(other.start())) {
                if (other.room().equalsIgnoreCase(row.room())) throw new ClientException("会场时间冲突："+other.number());
                if (!Collections.disjoint(participants(row),participants(other))) throw new ClientException("讲者或主持人时间冲突："+other.number());
            }
        }
        if ((previous==null ? 0 : previous.revision())!=row.revision()) throw new ClientException("场次版本已变化，请刷新");
        db.update("""
                INSERT INTO conf_program(conference_id,slot_no,title,room,speaker,chair,paper_no,starts_at,ends_at,
                  audience,outcome,presented_by,memo,revision,changed_by)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                ON DUPLICATE KEY UPDATE title=VALUES(title),room=VALUES(room),speaker=VALUES(speaker),chair=VALUES(chair),
                  paper_no=VALUES(paper_no),starts_at=VALUES(starts_at),ends_at=VALUES(ends_at),audience=VALUES(audience),
                  outcome=VALUES(outcome),presented_by=VALUES(presented_by),memo=VALUES(memo),revision=VALUES(revision),changed_by=VALUES(changed_by)
                """,id,row.number(),row.title(),row.room(),row.speaker(),row.chair(),row.paper(),Timestamp.from(from),
                Timestamp.from(until),String.join("\n",row.audience()),row.outcome(),presenter,row.memo(),row.revision()+1,user);
        if (previous!=null && (!previous.start().equals(row.start()) || !previous.end().equals(row.end())
                || !previous.room().equals(row.room()) || !previous.title().equals(row.title())
                || !previous.speaker().equalsIgnoreCase(row.speaker()) || !previous.chair().equalsIgnoreCase(row.chair())
                || "CANCELLED".equals(previous.outcome())!="CANCELLED".equals(row.outcome()))) {
            if (!"CANCELLED".equals(row.outcome()) && (!previous.room().equals(row.room())
                    || !previous.start().equals(row.start()) || !previous.end().equals(row.end()))) {
                db.update("""
                        INSERT INTO conf_program_move(conference_id,slot_no,revision,old_room,old_start,old_end,
                            new_room,new_start,new_end,changed_by) VALUES(?,?,?,?,?,?,?,?,?,?)
                        """,id,row.number(),row.revision()+1,previous.room(),
                        Timestamp.from(instant(previous.start(),meeting.zone())),Timestamp.from(instant(previous.end(),meeting.zone())),
                        row.room(),Timestamp.from(from),Timestamp.from(until),user);
            }
            var targets=recipients(previous);
            targets.addAll(recipients(row));
            String summary=previous.title()+" · "+previous.room()+" "+previous.start()+"–"+previous.end()+" → "
                    + ("CANCELLED".equals(row.outcome()) ? "已取消" : row.title()+" · "+row.room()+" "+row.start()+"–"+row.end())
                    +" ("+meeting.zone()+")";
            db.update("INSERT INTO conf_program_change(conference_id,slot_no,revision,summary,recipients,changed_by) VALUES(?,?,?,?,?,?)",
                    id,row.number(),row.revision()+1,summary,String.join("\n",targets),user);
        }
    }
}
