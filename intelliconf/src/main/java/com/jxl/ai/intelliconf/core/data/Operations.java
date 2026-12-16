package com.jxl.ai.intelliconf.core.data;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class Operations {
    private final JdbcTemplate db;
    private final ConferenceMemberRoleService members;

    public record Entry(@NotBlank String kind, @NotBlank @Size(max=100) String ref,
                        @NotBlank @Size(max=255) String label, @NotBlank String state,
                        @NotNull @Size(max=180) String contact, @NotNull @Size(max=150) String room,
                        LocalDateTime start, LocalDateTime end, @NotNull @Pattern(regexp="[A-Z]{3}") String currency,
                        @NotNull @PositiveOrZero @Digits(integer=14,fraction=2) BigDecimal amount,
                        @NotNull @Size(max=1500) String memo, @PositiveOrZero int revision) {}

    private static final Set<String> KINDS = Set.of("BUDGET","EXPENSE","VENUE","GUEST","SPONSOR","DELIVERY","RESULT");
    private static final Set<String> STATES = Set.of("OPEN","CONFIRMED","CANCELLED");

    private void authorize(Long id,String user,boolean write) {
        members.requireOrganizer(id,user);
        var result = db.queryForList("SELECT COALESCE(current_state,'') FROM conferences WHERE del_flag=0 AND id=?"
                + (write ? " FOR UPDATE" : ""),String.class,id);
        if (result.isEmpty() || (write && "ARCHIVED".equals(result.get(0)))) throw new ClientException("会议不存在或已归档");
    }

    public List<Entry> list(Long id,String user) {
        authorize(id,user,false);
        return db.query("""
                SELECT kind,reference_no,label,state,contact,room,starts_at,ends_at,currency,amount,memo,revision
                FROM conf_operation WHERE conference_id=? ORDER BY starts_at,reference_no
                """,(rs,n) -> new Entry(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),
                rs.getString(5),rs.getString(6),rs.getObject(7,LocalDateTime.class),rs.getObject(8,LocalDateTime.class),
                rs.getString(9),rs.getBigDecimal(10),rs.getString(11),rs.getInt(12)),id);
    }

    @Transactional
    public void save(Long id,String user,Entry e) {
        authorize(id,user,true);
        if (!KINDS.contains(e.kind()) || !STATES.contains(e.state())) throw new ClientException("记录类别或状态无效");
        if (e.end()!=null && e.start()!=null && !e.end().isAfter(e.start())) throw new ClientException("结束须晚于开始");
        if ("CONFIRMED".equals(e.state()) && e.memo().isBlank()) throw new ClientException("请注明核对依据或回执编号");
        if (e.revision()==0) {
            if (db.queryForObject("SELECT COUNT(*) FROM conf_operation WHERE conference_id=? AND kind=? AND reference_no=?",
                    Integer.class,id,e.kind(),e.ref().strip())>0) throw new ClientException("该编号已存在，请编辑原记录");
            db.update("""
                    INSERT INTO conf_operation(conference_id,kind,reference_no,label,state,contact,room,starts_at,ends_at,
                        currency,amount,memo,revision,changed_by) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,1,?)
                    """,id,e.kind(),e.ref().strip(),e.label().strip(),e.state(),e.contact().strip(),e.room().strip(),
                    e.start(),e.end(),e.currency(),e.amount(),e.memo().strip(),user);
        } else if (db.update("""
                UPDATE conf_operation SET label=?,state=?,contact=?,room=?,starts_at=?,ends_at=?,currency=?,amount=?,
                    memo=?,revision=revision+1,changed_by=? WHERE conference_id=? AND kind=? AND reference_no=? AND revision=?
                """,e.label().strip(),e.state(),e.contact().strip(),e.room().strip(),e.start(),e.end(),e.currency(),
                e.amount(),e.memo().strip(),user,id,e.kind(),e.ref().strip(),e.revision())!=1) {
            throw new ClientException("记录已变化，请刷新后重试");
        }
    }
}
