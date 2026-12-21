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
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ShiftService {
    private final JdbcTemplate db;
    private final ConferenceMemberRoleService members;
    private static final Set<String> POSITIONS=Set.of("SUPERVISOR","ROOM","RECEPTION","TECH","VOLUNTEER");

    public record Assignment(@NotBlank @Size(max=256) String username,@NotBlank @Size(max=80) String team,
            @NotBlank String position,@NotBlank @Size(max=120) String venue,
            @NotNull LocalDateTime start,@NotNull LocalDateTime end,
            @NotBlank @Size(max=1500) String instructions,@Positive Long replaces) {}
    public record Shift(long id,long conferenceId,String conference,String zone,String username,String team,
            String position,String venue,String start,String end,long startsAt,long endsAt,String state,
            String instructions,Long replaces) {}

    private static long account(String actor) {
        try { return Long.parseLong(actor); }
        catch (NumberFormatException error) { throw new ClientException("请重新登录"); }
    }

    private static final String MEETING = """
            JOIN conferences c ON c.id=s.conference_id AND c.del_flag=0
            JOIN sys_user u ON u.id=s.user_id
            LEFT JOIN conf_workflow_profile p ON p.conference_id=c.id
            """;
    private static final String ZONE = "COALESCE(JSON_UNQUOTE(JSON_EXTRACT(p.settings,'$.zone')),'Asia/Shanghai')";

    private void manager(long conf,String actor) {
        if (!members.canManageStaff(conf,actor) && !members.hasRole(conf,actor,"LOCAL_CHAIR"))
            throw new ClientException("仅会议创建者、受委托秘书和地方主席可以管理排班");
    }

    private static Timestamp instant(LocalDateTime local,ZoneId zone) {
        var offsets=zone.getRules().getValidOffsets(local);
        if (offsets.size()!=1) throw new ClientException("请避开夏令时跳过或重复的时刻");
        return Timestamp.from(local.toInstant(offsets.get(0)));
    }

    private record Meeting(ZoneId zone,Timestamp start,Timestamp end) {}
    private Meeting lock(long conf,String actor) {
        var rows=db.query("SELECT "+ZONE+"""
                ,c.conference_start_date,c.conference_end_date FROM conferences c
                LEFT JOIN conf_workflow_profile p ON p.conference_id=c.id
                WHERE c.id=? AND c.del_flag=0 AND COALESCE(c.current_state,'')!='ARCHIVED' FOR UPDATE
                """,(r,n)->new Meeting(ZoneId.of(r.getString(1)),r.getTimestamp(2),r.getTimestamp(3)),conf);
        manager(conf,actor);
        if (rows.isEmpty()) throw new ClientException("会议不存在或已归档");
        return rows.get(0);
    }

    // Locking reads also see shifts committed while the date editor was open.
    public static void checkWindow(JdbcTemplate db,long conf,java.util.Date start,java.util.Date end) {
        if (!db.queryForList("""
                SELECT id FROM conf_onsite_shift WHERE conference_id=? AND revoked_at IS NULL AND ends_at>NOW()
                  AND (starts_at < ? OR ends_at > ?) LIMIT 1 FOR UPDATE
                """,Long.class,conf,start,end).isEmpty())
            throw new ClientException("现场班次超出新会期，请先调整或撤销排班");
    }

    @Transactional
    public void assign(long conf,String actor,Assignment entry) {
        var meeting=lock(conf,actor);
        if (!POSITIONS.contains(entry.position())) throw new ClientException("岗位无效");
        Timestamp start=instant(entry.start(),meeting.zone()),end=instant(entry.end(),meeting.zone());
        if (!start.before(end) || !end.toInstant().isAfter(Instant.now())) throw new ClientException("班次时间无效或已结束");
        if (meeting.start()==null || meeting.end()==null || start.before(meeting.start()) || end.after(meeting.end()))
            throw new ClientException("班次须在已设置的会期内");
        // Serialize scheduling across conferences for the same account.
        var users=db.queryForList("SELECT id FROM sys_user WHERE username=? AND BINARY username=BINARY ? AND del_flag=0 FOR UPDATE",
                Long.class,entry.username().strip(),entry.username().strip());
        if (users.size()!=1) throw new ClientException("请填写有效的系统用户名");
        long user=users.get(0);
        if (!db.queryForList("""
                SELECT s.id FROM conf_onsite_shift s JOIN conferences c ON c.id=s.conference_id
                WHERE s.user_id=? AND s.revoked_at IS NULL AND s.starts_at<? AND s.ends_at>?
                  AND c.del_flag=0 AND COALESCE(c.current_state,'')!='ARCHIVED'
                  AND s.id<>? FOR UPDATE
                """,Long.class,user,end,start,entry.replaces()==null ? 0L : entry.replaces()).isEmpty())
            throw new ClientException("该人员已有重叠班次，请调整时间");
        if (entry.replaces()!=null) cancel(conf,entry.replaces(),actor);
        db.update("""
                INSERT INTO conf_onsite_shift(conference_id,user_id,team,position_code,venue,starts_at,ends_at,
                    instructions,created_by,replaces_id) VALUES(?,?,?,?,?,?,?,?,?,?)
                """,conf,user,entry.team().strip(),entry.position(),entry.venue().strip(),start,end,
                entry.instructions().strip(),account(actor),entry.replaces());
    }

    @Transactional
    public void revoke(long conf,long id,String actor) {
        lock(conf,actor);
        cancel(conf,id,actor);
    }

    private void cancel(long conf,long id,String actor) {
        if (db.update("""
                UPDATE conf_onsite_shift SET revoked_by=?,revoked_at=NOW() WHERE conference_id=? AND id=?
                AND revoked_at IS NULL AND ends_at>NOW()
                """,account(actor),conf,id)!=1) throw new ClientException("班次已变更或结束，请刷新");
    }

    public List<Shift> roster(long conf,String actor) {
        manager(conf,actor);
        return query(true,"WHERE s.conference_id=?",conf);
    }

    private static final String OWN = """
            WHERE s.user_id=? AND u.del_flag=0 AND COALESCE(c.current_state,'')!='ARCHIVED'
              AND s.revoked_at IS NULL AND s.ends_at>NOW()
              AND s.starts_at>=c.conference_start_date AND s.ends_at<=c.conference_end_date
            """;

    public List<Shift> mine(String actor) {
        return query(false,OWN,account(actor));
    }

    public Shift detail(long conf,long id,String actor) {
        var rows=query(false,OWN+" AND s.conference_id=? AND s.id=? AND s.starts_at<=NOW()",account(actor),conf,id);
        if (rows.isEmpty()) throw new ClientException("班次未开始、已失效或无权访问");
        return rows.get(0);
    }

    private List<Shift> query(boolean manager,String condition,Object... args) {
        String sql="""
                SELECT s.id,s.conference_id,c.title,s.team,s.position_code,s.venue,s.starts_at,s.ends_at,
                  CASE WHEN s.revoked_at IS NOT NULL THEN 'REVOKED' WHEN s.ends_at<=NOW() THEN 'ENDED'
                       WHEN s.starts_at>NOW() THEN 'UPCOMING' ELSE 'ACTIVE' END AS shift_state,
                  s.instructions,u.username,s.replaces_id,
                """+ZONE+" AS zone FROM conf_onsite_shift s "+MEETING+condition+" ORDER BY s.starts_at,s.id";
        return db.query(sql,(r,n)-> {
            var zone=ZoneId.of(r.getString("zone"));
            var start=r.getTimestamp("starts_at").toInstant();
            var end=r.getTimestamp("ends_at").toInstant();
            String state=r.getString("shift_state");
            return new Shift(r.getLong("id"),r.getLong("conference_id"),r.getString("title"),zone.getId(),
                    manager ? r.getString("username") : null,r.getString("team"),r.getString("position_code"),
                    r.getString("venue"),LocalDateTime.ofInstant(start,zone).toString(),LocalDateTime.ofInstant(end,zone).toString(),
                    start.toEpochMilli(),end.toEpochMilli(),state,
                    manager || "ACTIVE".equals(state) ? r.getString("instructions") : null,
                    manager ? r.getObject("replaces_id",Long.class) : null);
        },args);
    }
}
