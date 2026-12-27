package com.jxl.ai.intelliconf.core.data;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

@Service
@RequiredArgsConstructor
public class FieldService {
    private final JdbcTemplate db;
    private final ShiftService shifts;

    public record Entry(@NotNull @Pattern(regexp="[A-Za-z0-9_-]{16,64}") String requestId,
                        @NotBlank String kind,@NotBlank @Size(max=160) String subject,
                        @NotBlank @Size(max=500) String note,Long target,Integer revision,@Email @Size(max=150) String email) {
        public Entry(String requestId,String kind,String subject,String note,Long target,Integer revision) {
            this(requestId,kind,subject,note,target,revision,null);
        }
    }
    public record Event(long id,long source,String kind,String subject,String note,String state,Long target,
                        String created,Long claimedBy,Long finishedBy,String result) {}
    public record Slot(String number,String title,String start,String end,String outcome,int revision,boolean started) {}
    public record Target(long id,String position,String start,String end) {}
    public record Move(String number,String fromRoom,String fromStart,String toRoom,String toStart,String toEnd) {}
    public record Board(List<Event> events,List<Slot> slots,List<Target> targets,List<Move> moves) {}

    private static boolean reports(ShiftService.Shift shift) {
        return Set.of("ROOM","SUPERVISOR").contains(shift.position());
    }

    private ShiftService.Shift lock(long conf,long shift,String actor) {
        // Match the roster lock order so changes to the shift and the program cannot race an action.
        if (db.queryForList("SELECT id FROM conferences WHERE id=? AND del_flag=0 FOR UPDATE",Long.class,conf).isEmpty())
            throw new ClientException("会议不可用");
        return shifts.detail(conf,shift,actor);
    }

    private static String local(Timestamp value,ZoneId zone) {
        return LocalDateTime.ofInstant(value.toInstant(),zone).toString();
    }

    private List<Target> targets(ShiftService.Shift s) {
        var zone=ZoneId.of(s.zone());
        return db.query("""
                SELECT id,position_code,starts_at,ends_at FROM conf_onsite_shift
                WHERE conference_id=? AND BINARY venue=BINARY ? AND BINARY team=BINARY ? AND id<>?
                AND revoked_at IS NULL AND ends_at>NOW() AND ends_at>=?
                ORDER BY starts_at,id
                """,(r,n)->new Target(r.getLong(1),r.getString(2),local(r.getTimestamp(3),zone),
                local(r.getTimestamp(4),zone)),s.conferenceId(),s.venue(),s.team(),s.id(),new Timestamp(s.endsAt()));
    }

    @Transactional(readOnly=true)
    public Board board(long conf,long shift,String actor) {
        var s=shifts.detail(conf,shift,actor);
        var zone=ZoneId.of(s.zone());
        List<Slot> slots=reports(s) ? db.query("""
                SELECT slot_no,title,starts_at,ends_at,outcome,revision,starts_at<=NOW()
                FROM conf_program WHERE conference_id=? AND BINARY room=BINARY ? AND outcome<>'CANCELLED'
                  AND starts_at<? AND ends_at>? ORDER BY starts_at
                """,(r,n)->new Slot(r.getString(1),r.getString(2),local(r.getTimestamp(3),zone),
                local(r.getTimestamp(4),zone),r.getString(5),r.getInt(6),r.getBoolean(7)),
                conf,s.venue(),new Timestamp(s.endsAt()),new Timestamp(s.startsAt())) : List.of();
        var events=db.query("""
                SELECT e.*,CASE WHEN e.state='PENDING' AND (dest.revoked_at IS NOT NULL OR dest.ends_at<=NOW())
                    THEN 'EXPIRED' ELSE e.state END AS visible_state
                FROM conf_onsite_event e JOIN conf_onsite_shift src ON src.id=e.shift_id AND src.conference_id=e.conference_id
                LEFT JOIN conf_onsite_shift dest ON dest.id=e.target_shift AND dest.conference_id=e.conference_id
                WHERE e.conference_id=? AND (e.shift_id=? OR e.target_shift=?
                  OR (? AND e.kind<>'HANDOFF' AND BINARY src.venue=BINARY ?))
                ORDER BY e.id DESC
                """,(r,n)->new Event(r.getLong("id"),r.getLong("shift_id"),r.getString("kind"),
                r.getString("subject"),r.getString("note"),r.getString("visible_state"),r.getObject("target_shift",Long.class),
                local(r.getTimestamp("created_at"),zone),r.getObject("claimed_by",Long.class),
                r.getObject("finished_by",Long.class),Set.of("CHECK_IN","SUBSTITUTE").contains(r.getString("kind"))
                        ? null : r.getString("result_note")),
                conf,shift,shift,"SUPERVISOR".equals(s.position()),s.venue());
        var moves=db.query("""
                SELECT m.slot_no,m.old_room,m.old_start,p.room,p.starts_at,p.ends_at
                FROM conf_program_move m JOIN conf_program p
                    ON m.conference_id=p.conference_id AND m.slot_no=p.slot_no
                WHERE m.conference_id=? AND p.outcome<>'CANCELLED'
                AND m.revision=(SELECT MAX(n.revision) FROM conf_program_move n
                    WHERE n.conference_id=m.conference_id AND n.slot_no=m.slot_no
                    AND ((BINARY n.old_room=BINARY ? AND n.old_start<? AND n.old_end>?)
                      OR (BINARY n.new_room=BINARY ? AND n.new_start<? AND n.new_end>?)))
                ORDER BY p.starts_at,m.slot_no
                """,(r,n)->new Move(r.getString(1),r.getString(2),local(r.getTimestamp(3),zone),
                r.getString(4),local(r.getTimestamp(5),zone),local(r.getTimestamp(6),zone)),
                conf,s.venue(),new Timestamp(s.endsAt()),new Timestamp(s.startsAt()),
                s.venue(),new Timestamp(s.endsAt()),new Timestamp(s.startsAt()));
        return new Board(events,slots,targets(s),moves);
    }

    @Transactional
    public void post(long conf,long shift,String actor,Entry entry) {
        var s=lock(conf,shift,actor);
        String kind=entry.kind(), name=entry.subject().strip();
        boolean checkIn="CHECK_IN".equals(kind), substitute="SUBSTITUTE".equals(kind);
        String email=Objects.toString(entry.email(),"").strip().toLowerCase(Locale.ROOT);
        if ((checkIn || substitute) && email.isBlank()) throw new ClientException("请填写邮箱");
        String subject=checkIn ? "签到 "+entry.requestId().substring(0,8) : name;
        String note=checkIn ? "已核验姓名与邮箱" : entry.note().strip();
        // Only retain a request fingerprint in the event, not the attendee's name or email.
        String fingerprint=checkIn || substitute ? cn.hutool.crypto.digest.DigestUtil.sha256Hex(
                entry.requestId()+"\n"+email+"\n"+name+"\n"+entry.revision()) : null;
        if (subject.isBlank() || note.isBlank()) throw new ClientException("请填写事项和说明");
        Long target="HANDOFF".equals(kind) ? entry.target() : null;
        var existing=db.queryForList("""
                SELECT kind,subject,note,target_shift,result_note FROM conf_onsite_event
                WHERE conference_id=? AND shift_id=? AND request_id=?
                """,conf,shift,entry.requestId());
        if (!existing.isEmpty()) {
            var old=existing.get(0);
            if (kind.equals(old.get("kind")) && subject.equals(old.get("subject"))
                    && note.equals(old.get("note")) && Objects.equals(target,old.get("target_shift"))
                    && (fingerprint==null || fingerprint.equals(old.get("result_note")))) return;
            throw new ClientException("请求编号已使用，请刷新核对记录");
        }
        String state=switch(kind) {
            case "CHECK_IN" -> {
                if (!"RECEPTION".equals(s.position())) throw new ClientException("仅当班接待岗可办理签到");
                if (db.update("""
                        UPDATE conf_registration SET checked_in_at=NOW(),revision=revision+1,changed_by=?
                        WHERE conference_id=? AND email=? AND BINARY name=BINARY ? AND checked_in_at IS NULL
                        AND state IN ('PAID','WAIVED','FREE')
                        """,actor,conf,email,name)!=1) throw new ClientException("请核对姓名、邮箱、报名状态及是否已签到");
                yield "CONFIRMED";
            }
            case "CHECK" -> "OK";
            case "FAULT","ISSUE" -> "OPEN";
            case "HANDOFF" -> {
                if (target==null || targets(s).stream().noneMatch(t->t.id()==target))
                    throw new ClientException("请选择同会场同组的有效接班班次");
                yield "PENDING";
            }
            case "PRESENTED","ABSENT","SUBSTITUTE" -> {
                if (!reports(s) || entry.revision()==null) throw new ClientException("当前岗位不可确认报告");
                if (substitute && db.queryForObject("""
                        SELECT COUNT(*) FROM conf_program p WHERE p.conference_id=? AND p.slot_no=?
                        AND BINARY p.room=BINARY ? AND p.speaker<>? AND p.revision=?
                        AND p.starts_at<? AND p.ends_at>? AND p.outcome='PLANNED' AND p.starts_at<=NOW()
                        AND NOT EXISTS (SELECT 1 FROM conf_program other
                            WHERE other.conference_id=p.conference_id AND other.slot_no<>p.slot_no
                            AND other.outcome<>'CANCELLED' AND other.starts_at<p.ends_at AND other.ends_at>p.starts_at
                            AND ? IN (other.speaker,other.chair,other.presented_by))
                        """,Integer.class,conf,subject,s.venue(),email,entry.revision(),new Timestamp(s.endsAt()),
                        new Timestamp(s.startsAt()),email)!=1) throw new ClientException("请核对场次、代讲人及其时间冲突");
                int count=db.update("""
                        UPDATE conf_program p SET outcome=?,presented_by=IF(?='PRESENTED',speaker,?),
                            memo=?,revision=revision+1,changed_by=?
                        WHERE conference_id=? AND BINARY room=BINARY ? AND slot_no=? AND revision=?
                            AND outcome='PLANNED' AND starts_at<=NOW() AND starts_at<? AND ends_at>?
                            AND (paper_no='' OR EXISTS (SELECT 1 FROM conf_paper a WHERE a.conference_id=p.conference_id
                                 AND a.paper_no=p.paper_no AND a.decision='ACCEPTED'))
                        """,kind,kind,substitute ? email : "",note,actor,conf,s.venue(),subject,entry.revision(),
                        new Timestamp(s.endsAt()),new Timestamp(s.startsAt()));
                if (count!=1) throw new ClientException("场次尚未开始、已变更或不在值班范围，请刷新核对");
                yield "CONFIRMED";
            }
            default -> throw new ClientException("不支持的操作");
        };
        db.update("""
                INSERT INTO conf_onsite_event(conference_id,shift_id,request_id,kind,subject,note,state,target_shift,result_note)
                VALUES(?,?,?,?,?,?,?,?,?)
                """,conf,shift,entry.requestId(),kind,subject,note,state,target,fingerprint);
    }

    @Transactional
    public void act(long conf,long shift,String actor,long event,String action,String note) {
        var s=lock(conf,shift,actor);
        String result=Objects.toString(note,"").strip();
        if (result.length()>500 || (!"CLAIM".equals(action) && result.isEmpty()))
            throw new ClientException("请填写不超过 500 字的办理结果");
        int count;
        if ("ACK".equals(action)) {
            count=db.update("""
                    UPDATE conf_onsite_event SET state='RECEIVED',finished_by=?,finished_at=NOW(),result_note=?
                    WHERE conference_id=? AND id=? AND kind='HANDOFF' AND target_shift=? AND state='PENDING'
                    """,shift,result,conf,event,shift);
        } else {
            if (!"SUPERVISOR".equals(s.position())) throw new ClientException("仅本会场当班主管可处理异常");
            String scope="""
                    WHERE e.conference_id=? AND e.id=? AND e.kind IN ('ISSUE','FAULT')
                      AND EXISTS (SELECT 1 FROM conf_onsite_shift src WHERE src.id=e.shift_id
                          AND src.conference_id=e.conference_id AND BINARY src.venue=BINARY ?)
                    """;
            count=switch(action) {
                case "CLAIM" -> db.update("""
                        UPDATE conf_onsite_event e SET state='HANDLING',claimed_by=?,claimed_at=NOW()
                        """+scope+" AND e.state='OPEN'",shift,conf,event,s.venue());
                case "RESOLVE" -> db.update("""
                        UPDATE conf_onsite_event e SET state='RESOLVED',finished_by=?,finished_at=NOW(),result_note=?
                        """+scope+" AND e.state='HANDLING'",shift,result,conf,event,s.venue());
                default -> throw new ClientException("未知操作");
            };
        }
        if (count!=1) throw new ClientException("无权处理或状态已更新，请刷新");
    }
}
