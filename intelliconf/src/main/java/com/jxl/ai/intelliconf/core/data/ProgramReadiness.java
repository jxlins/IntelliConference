package com.jxl.ai.intelliconf.core.data;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ProgramReadiness {
    private final JdbcTemplate db;
    public static final Set<String> TASKS = Set.of("CONFIRM_PRESENTER_LIST","SCHEDULE_TECHNICAL_SESSIONS",
            "CONFIRM_VENUE_AND_ROOMS","CHECK_PROGRAM_CONFLICTS","PUBLISH_FINAL_PROGRAM",
            "VOLUNTEER_ROTA","FINAL_READINESS_CHECK");
    public record Paper(String number,String title,List<String> authors,String email,int revision,
                        String evidence,String slot,boolean matches,boolean registered,boolean exception) {}
    public record Checks(boolean submissions,boolean signed,boolean venueRequired,boolean staffRequired,
                         int slots,List<Paper> papers,List<String> rooms,List<String> unconfirmed,
                         List<String> unstaffed,List<String> conflicts) {}
    private record Schedule(String number,String paper,String room,String speaker,String chair,String actual,
                            Instant start,Instant end) {}
    private record Window(Instant start,Instant end) {}
    private record Profile(boolean papers,boolean venue,boolean staff) {}

    // Adjacent shifts may hand over at the exact same instant. Even a short gap breaks coverage.
    private static boolean staffed(Schedule slot,List<Window> shifts) {
        Instant until=slot.start();
        for (var shift:shifts) {
            if (shift.start().isAfter(until)) break;
            if (shift.end().isAfter(until)) until=shift.end();
            if (!until.isBefore(slot.end())) return true;
        }
        return false;
    }

    private Map<String,List<Window>> shifts(long id) {
        var result=new HashMap<String,List<Window>>();
        db.query("""
                SELECT s.venue,s.starts_at,s.ends_at FROM conf_onsite_shift s
                JOIN sys_user u ON u.id=s.user_id AND u.del_flag=0
                JOIN conferences c ON c.id=s.conference_id
                WHERE s.conference_id=? AND s.revoked_at IS NULL AND s.position_code IN ('ROOM','SUPERVISOR')
                AND s.starts_at>=c.conference_start_date AND s.ends_at<=c.conference_end_date
                ORDER BY s.starts_at
                """,rs -> {
            result.computeIfAbsent(rs.getString(1),k -> new ArrayList<>())
                    .add(new Window(rs.getTimestamp(2).toInstant(),rs.getTimestamp(3).toInstant()));
        },id);
        return result;
    }

    private List<Paper> papers(long id,Map<String,Schedule> assigned,boolean editor) {
        var authors=new HashMap<String,List<String>>();
        if (editor) db.query("""
                SELECT a.paper_no,c.email FROM conf_paper_author a JOIN conf_contact_pool c ON c.id=a.contact_id
                WHERE a.conference_id=? AND EXISTS (SELECT 1 FROM conf_member m
                    WHERE m.conf_id=a.conference_id AND m.contact_id=c.id) ORDER BY a.paper_no,a.position_no
                """,rs -> { authors.computeIfAbsent(rs.getString(1),k -> new ArrayList<>()).add(rs.getString(2)); },id);
        var exempt=PaperExceptions.approved(db,id,"REGISTRATION");
        return db.query("""
                SELECT p.paper_no,p.title,x.email,x.revision,x.evidence,r.email IS NOT NULL
                FROM conf_paper p LEFT JOIN conf_paper_presenter x ON x.conference_id=p.conference_id
                  AND x.paper_no=p.paper_no AND x.revision=(SELECT MAX(v.revision) FROM conf_paper_presenter v
                     WHERE v.conference_id=p.conference_id AND v.paper_no=p.paper_no)
                LEFT JOIN conf_registration r ON r.conference_id=p.conference_id AND r.email=x.email
                  AND r.state IN ('PAID','FREE','WAIVED')
                WHERE p.conference_id=? AND p.decision='ACCEPTED' ORDER BY p.paper_no
                """,(rs,n)->{
            String number=rs.getString(1), email=rs.getString(3);
            var slot=assigned.get(number);
            return new Paper(number,rs.getString(2),authors.getOrDefault(number,List.of()),email,rs.getInt(4),
                    editor ? rs.getString(5) : null,slot==null ? null : slot.number(),
                    slot!=null && slot.speaker().equalsIgnoreCase(email),rs.getBoolean(6),exempt.contains(number));
        },id);
    }

    Checks inspect(long id,boolean paperRead,boolean editor) {
        var profile=db.query("""
                SELECT JSON_CONTAINS(settings,JSON_QUOTE('papers'),'$.features'),
                       JSON_UNQUOTE(JSON_EXTRACT(settings,'$.mode'))<>'ONLINE',
                       JSON_CONTAINS(settings,JSON_QUOTE('volunteers'),'$.features')
                FROM conf_workflow_profile WHERE conference_id=?
                """,(rs,n)->new Profile(rs.getBoolean(1),rs.getBoolean(2),rs.getBoolean(3)),id)
                .stream().findFirst().orElse(null);
        if (profile==null) return null;
        var schedule=db.query("""
                SELECT slot_no,paper_no,room,speaker,chair,presented_by,starts_at,ends_at
                FROM conf_program WHERE conference_id=? AND outcome<>'CANCELLED' ORDER BY starts_at,slot_no
                """,(r,n)->new Schedule(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),
                        r.getString(6),r.getTimestamp(7).toInstant(),r.getTimestamp(8).toInstant()),id);
        var rooms=db.queryForList("""
                SELECT DISTINCT TRIM(room) FROM conf_operation WHERE conference_id=? AND kind='VENUE'
                AND state='CONFIRMED' AND TRIM(room)<>'' ORDER BY TRIM(room)
                """,String.class,id);
        var roster=shifts(id);
        var unconfirmed=new LinkedHashSet<String>();
        var unstaffed=new ArrayList<String>();
        var conflicts=new LinkedHashSet<String>();
        var assigned=new HashMap<String,Schedule>();
        // For each room/person the interval ending last is sufficient to detect overlap.
        var latest=new TreeMap<String,Schedule>(String.CASE_INSENSITIVE_ORDER);
        for (var slot:schedule) {
            if (profile.venue() && !rooms.contains(slot.room())) unconfirmed.add(slot.room());
            if (!staffed(slot,roster.getOrDefault(slot.room(),List.of()))) unstaffed.add(slot.number());
            if (!slot.paper().isBlank() && assigned.putIfAbsent(slot.paper(),slot)!=null)
                conflicts.add(slot.number()+" · 稿件重复排期");
            var keys=new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            keys.add("room:"+slot.room());
            keys.add("person:"+slot.speaker());
            keys.add("person:"+slot.chair());
            if (!slot.actual().isBlank()) keys.add("person:"+slot.actual());
            for (var key:keys) {
                var before=latest.get(key);
                if (before!=null && before.end().isAfter(slot.start()))
                    conflicts.add(before.number()+" / "+slot.number()+(key.startsWith("room:")?" · 会场冲突":" · 人员冲突"));
                if (before==null || before.end().isBefore(slot.end())) latest.put(key,slot);
            }
        }
        var list=profile.papers() && paperRead ? papers(id,assigned,editor) : List.<Paper>of();
        return new Checks(profile.papers(),profile.papers() && ResultBatches.signed(db,id),profile.venue(),profile.staff(),
                schedule.size(),list,rooms,List.copyOf(unconfirmed),unstaffed,List.copyOf(conflicts));
    }

    public String issue(long id,String task) {
        if (!TASKS.contains(task)) return null;
        var check=inspect(id,true,false);
        if (check==null) return null;
        boolean publish="PUBLISH_FINAL_PROGRAM".equals(task), ready="FINAL_READINESS_CHECK".equals(task);
        if ("CONFIRM_VENUE_AND_ROOMS".equals(task)) {
            if (check.venueRequired() && (check.rooms().isEmpty() || !check.unconfirmed().isEmpty()))
                return "请在会务台账确认会场并填写对应地点";
            return null;
        }
        if ("VOLUNTEER_ROTA".equals(task))
            return check.slots()==0 || !check.unstaffed().isEmpty() ? "请先安排场次并补齐会场班次" : null;
        if (check.submissions()) {
            if (!check.signed()) return "请先签收最新录用名单";
            if (check.papers().stream().anyMatch(p->p.email()==null)) return "还有录用稿未确认报告人";
            if ("CONFIRM_PRESENTER_LIST".equals(task)) return null;
            if (check.papers().stream().anyMatch(p->p.slot()==null)) return "还有录用稿未排期，请到议程与现场核对";
            if (check.papers().stream().anyMatch(p->!p.matches())) return "场次报告人与确认名单不一致";
            if ((publish || ready) && check.papers().stream().anyMatch(p->!p.registered() && !p.exception()))
                return "还有论文报告人未有效注册，请核对登记或注册例外";
        }
        if (check.slots()==0) return "请先安排有效场次";
        if (!check.conflicts().isEmpty()) return "请先处理议程中的会场或人员冲突";
        if ((publish || ready) && !check.unconfirmed().isEmpty()) return "议程中仍有会场未在会务台账确认";
        if (ready && check.staffRequired() && !check.unstaffed().isEmpty()) return "请补齐覆盖场次全程的会场岗位或主管班次";
        return null;
    }
}
