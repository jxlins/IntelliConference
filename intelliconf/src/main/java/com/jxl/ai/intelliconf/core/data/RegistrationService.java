package com.jxl.ai.intelliconf.core.data;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.dto.resp.ContactDTO;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.*;

@Service
@RequiredArgsConstructor
public class RegistrationService {
    private final JdbcTemplate db;
    private final ConferenceMemberRoleService members;

    public record Registration(@Email @NotBlank @Size(max=150) String email, @NotBlank @Size(max=100) String name,
            @NotBlank String state, @Pattern(regexp="[A-Z]{3}") @NotNull String currency,
            @NotNull @PositiveOrZero @Digits(integer=14,fraction=2) BigDecimal amount,
            @NotNull @Size(max=300) String receipt, @NotNull List<@NotBlank @Size(max=80) String> papers,
            @PositiveOrZero int revision, String checkedIn) {}
    public record Gap(String number, String title, List<String> emails) {}
    public record Ledger(List<Registration> rows,List<Gap> gaps,boolean archived) {}

    private boolean access(long id,String user,boolean write) {
        members.requireOrganizer(id,user);
        var result=db.queryForList("SELECT COALESCE(current_state,'') FROM conferences WHERE id=? AND del_flag=0"
                +(write ? " FOR UPDATE" : ""), String.class,id);
        if (result.isEmpty()) throw new ClientException("未找到会议");
        boolean archived = "ARCHIVED".equals(result.get(0));
        if (write && archived) throw new ClientException("已归档会议只可查阅");
        return archived;
    }

    public boolean configured(long id) {
        return db.queryForObject("SELECT COUNT(*) FROM conf_workflow_profile WHERE conference_id=?",Integer.class,id)>0;
    }

    public List<Gap> gaps(long id) {
        Map<String,Gap> missing=new LinkedHashMap<>();
        db.query("""
                SELECT p.paper_no,p.title,c.email FROM conf_paper p
                LEFT JOIN conf_paper_author a ON a.conference_id=p.conference_id AND a.paper_no=p.paper_no
                LEFT JOIN conf_contact_pool c ON c.id=a.contact_id AND EXISTS
                    (SELECT 1 FROM conf_member m WHERE m.conf_id=p.conference_id AND m.contact_id=c.id)
                WHERE p.conference_id=? AND p.decision='ACCEPTED' AND NOT EXISTS (
                    SELECT 1 FROM conf_registration_paper x JOIN conf_registration r
                    ON x.conference_id=r.conference_id AND x.email=r.email
                    WHERE x.conference_id=p.conference_id AND x.paper_no=p.paper_no
                    AND r.state IN ('PAID','WAIVED','FREE'))
                ORDER BY p.paper_no,a.position_no
                """,rs -> {
            String number=rs.getString(1);
            missing.putIfAbsent(number,new Gap(number,rs.getString(2),new ArrayList<>()));
            String email=rs.getString(3);
            if (email!=null && !email.isBlank()) missing.get(number).emails().add(email.strip().toLowerCase(Locale.ROOT));
        },id);
        PaperExceptions.approved(db,id,"REGISTRATION").forEach(missing::remove);
        return List.copyOf(missing.values());
    }

    public List<ContactDTO> reminders(long id) {
        if (needsSignature(id)) throw new ClientException("最新录用名单尚未签收，请先在论文与作者核对");
        return gaps(id).stream().flatMap(g -> g.emails().stream()).distinct()
                .map(email -> ContactDTO.builder().name("Author").email(email).build()).toList();
    }

    public boolean needsSignature(long id) {
        return feature(id,"papers") && !ResultBatches.signed(db,id);
    }

    public boolean feature(long id,String feature) { return PaperExceptions.enabled(db,id,feature); }
    public int batchVersion(long id) { return ResultBatches.version(db,id); }
    public List<String> pendingExceptions(long id,String kind) {
        return db.queryForList("""
                SELECT paper_no FROM conf_paper_exception WHERE conference_id=? AND kind=?
                AND closed_at IS NULL AND decision='PENDING' ORDER BY paper_no
                """,String.class,id,kind);
    }

    public String resultIssue(long id) {
        return db.queryForObject("""
                SELECT CASE WHEN COUNT(*)=0 THEN '请先由程序主席导入本会论文结果'
                    WHEN SUM(decision='PENDING')>0 THEN '仍有未决稿，请先核对外部评审结果'
                    ELSE NULL END FROM conf_paper WHERE conference_id=?
                """,String.class,id);
    }

    public record Coverage(String issue, List<String> missing, boolean zeroAccepted) {}

    public Coverage materials(long id,String kind) {
        String issue=resultIssue(id);
        if (issue!=null) return new Coverage(issue,List.of(),false);
        var approved=PaperExceptions.approved(db,id,kind);
        var missing=db.queryForList("""
                SELECT p.paper_no FROM conf_paper p WHERE p.conference_id=? AND p.decision='ACCEPTED'
                AND COALESCE((SELECT m.confirmed FROM conf_paper_milestone m
                    WHERE m.conference_id=p.conference_id AND m.paper_no=p.paper_no AND m.kind=?
                    ORDER BY m.revision DESC LIMIT 1),0)=0 ORDER BY p.paper_no
                """,String.class,id,kind).stream().filter(n -> !approved.contains(n)).toList();
        boolean zero=db.queryForObject("SELECT COUNT(*) FROM conf_paper WHERE conference_id=? AND decision='ACCEPTED'",Integer.class,id)==0;
        return new Coverage(missing.isEmpty() ? null : "尚有 "+missing.size()+" 篇录用稿缺少"+("FINAL".equals(kind)?"终稿":"版权授权"),
                missing,zero);
    }

    public Coverage coverage(long id) {
        String issue = resultIssue(id);
        if (issue != null) return new Coverage(issue,List.of(),false);
        var missing = gaps(id).stream().map(Gap::number).toList();
        boolean zero = db.queryForObject("SELECT COUNT(*) FROM conf_paper WHERE conference_id=? AND decision='ACCEPTED'",Integer.class,id)==0;
        return new Coverage(missing.isEmpty() ? null : "尚有 " + missing.size() + " 篇录用稿缺少有效注册",
                missing,zero);
    }

    @Transactional(readOnly=true)
    public Ledger ledger(long id,String actor) {
        boolean archived=access(id,actor,false);
        var links=new HashMap<String,List<String>>();
        db.query("SELECT email,paper_no FROM conf_registration_paper WHERE conference_id=? ORDER BY paper_no",rs -> {
            links.computeIfAbsent(rs.getString(1),key -> new ArrayList<>()).add(rs.getString(2));
        },id);
        var rows=db.query("""
                SELECT email,name,state,currency,amount,receipt,revision,checked_in_at
                FROM conf_registration WHERE conference_id=? ORDER BY changed_at DESC,email
                """,(rs,n) -> new Registration(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),
                rs.getBigDecimal(5),rs.getString(6),links.getOrDefault(rs.getString(1),List.of()),
                rs.getInt(7),rs.getString(8)),id);
        return new Ledger(rows,gaps(id),archived);
    }

    @Transactional
    public void save(long id,String actor,Registration r) {
        access(id,actor,true);
        String email=r.email().strip().toLowerCase(Locale.ROOT);
        if (!Set.of("PENDING","PAID","FREE","WAIVED","REFUNDED").contains(r.state())) throw new ClientException("状态无效");
        if (Set.of("PAID","WAIVED","REFUNDED").contains(r.state()) && r.receipt().isBlank())
            throw new ClientException("请填写收款、退款凭据或减免批准依据");
        if ("PAID".equals(r.state()) && r.amount().signum()<=0) throw new ClientException("实收金额必须大于零");
        if (Set.of("FREE","WAIVED").contains(r.state()) && r.amount().signum()!=0) throw new ClientException("免费或减免的实收应为零");
        if ("FREE".equals(r.state()) && db.queryForObject("""
                SELECT COUNT(*) FROM conf_workflow_profile WHERE conference_id=?
                  AND JSON_CONTAINS(settings,JSON_QUOTE('paid'),'$.features')
                """,Integer.class,id)>0) throw new ClientException("收费会议请登记减免依据");
        var numbers=new LinkedHashSet<String>();
        for (String raw:r.papers()) {
            String number=raw.strip();
            if (!numbers.add(number)) continue;
            if (db.queryForObject("""
                    SELECT COUNT(*) FROM conf_paper p JOIN conf_paper_author a
                    ON p.conference_id=a.conference_id AND p.paper_no=a.paper_no
                    JOIN conf_contact_pool c ON a.contact_id=c.id
                    JOIN conf_member m ON m.conf_id=p.conference_id AND m.contact_id=c.id
                    WHERE p.conference_id=? AND p.paper_no=? AND p.decision='ACCEPTED' AND LOWER(TRIM(c.email))=?
                    """,Integer.class,id,number,email)==0) throw new ClientException("非本会议录用稿或作者邮箱不匹配：" + number);
        }
        if (r.revision()==0) {
            if (db.queryForObject("SELECT COUNT(*) FROM conf_registration WHERE conference_id=? AND email=?",Integer.class,id,email)>0)
                throw new ClientException("邮箱已登记，请编辑原记录");
            db.update("""
                    INSERT INTO conf_registration(conference_id,email,name,state,currency,amount,receipt,revision,changed_by)
                    VALUES(?,?,?,?,?,?,?,1,?)
                    """,id,email,r.name(),r.state(),r.currency(),r.amount(),r.receipt(),actor);
        } else if (db.update("""
                UPDATE conf_registration SET name=?,state=?,currency=?,amount=?,receipt=?,changed_by=?,revision=revision+1
                WHERE conference_id=? AND email=? AND revision=?
                """,r.name(),r.state(),r.currency(),r.amount(),r.receipt(),actor,id,email,r.revision())!=1)
            throw new ClientException("记录已变化，请刷新后重试");
        db.update("DELETE FROM conf_registration_paper WHERE conference_id=? AND email=?",id,email);
        for (String number:numbers) {
            db.update("INSERT INTO conf_registration_paper(conference_id,email,paper_no) VALUES(?,?,?)",id,email,number);
            if (Set.of("PAID","WAIVED","FREE").contains(r.state()))
                PaperExceptions.resolve(db,id,number,"REGISTRATION",actor);
        }
    }

    @Transactional
    public void checkIn(long id,String actor,String email) {
        access(id,actor,true);
        if (db.update("""
                UPDATE conf_registration SET checked_in_at=NOW(),revision=revision+1,changed_by=?
                WHERE conference_id=? AND email=? AND state IN ('PAID','WAIVED','FREE') AND checked_in_at IS NULL
                """,actor,id,email)!=1) throw new ClientException("签到已记录或当前报名无效");
    }
}
