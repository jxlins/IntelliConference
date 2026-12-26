package com.jxl.ai.intelliconf.core.data;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PaperLedger {
    private final JdbcTemplate db;
    private final ConferenceMemberRoleService members;

    public record Paper(@NotBlank @Size(max=80) String number, @NotBlank @Size(max=1000) String title,
                        @NotNull @Pattern(regexp="PENDING|ACCEPTED|REJECTED|WITHDRAWN") String decision,
                        @NotEmpty @Size(max=100) List<@Email @NotBlank @Size(max=150) String> authors) {}
    public record Change(Paper paper, String status) {}

    static Paper normalize(Paper row) {
        return new Paper(row.number().strip(), row.title().strip(), row.decision(),
                row.authors().stream().map(email -> email.strip().toLowerCase(Locale.ROOT)).toList());
    }

    static String classify(Paper paper, Map<String, Paper> existing, Map<String, Long> contacts) {
        if (new HashSet<>(paper.authors()).size() != paper.authors().size()) return "作者重复";
        for (String email : paper.authors()) {
            if (contacts.getOrDefault(email, 0L) <= 0) return "会议成员缺失或不唯一：" + email;
        }
        Paper previous = existing.get(paper.number());
        if (previous == null) return "新增";
        if ("PENDING".equals(previous.decision()) && Set.of("ACCEPTED","REJECTED","WITHDRAWN").contains(paper.decision())
                && previous.title().equals(paper.title()) && previous.authors().equals(paper.authors())) {
            return "补录决议";
        }
        return previous.equals(paper) ? "已存在" : "同编号内容冲突";
    }

    private void authorize(Long id, String actor, boolean lock, boolean importing) {
        var access = DataAccess.forRoles(members.getRoleCodes(id,actor));
        if (importing ? !access.paperWrite() : !access.paperRead()) throw new ClientException("无权操作论文台账");
        var ids = db.queryForList("SELECT id FROM conferences WHERE id=? AND del_flag=0"
                + (importing ? " AND COALESCE(current_state,'')<>'ARCHIVED'" : "")
                + (lock ? " FOR UPDATE" : ""), Long.class, id);
        if (ids.isEmpty()) throw new ClientException("会议不存在");
    }

    public List<Paper> list(Long id, String actor) {
        authorize(id, actor, false, false);
        return readPapers(id);
    }

    private List<Paper> readPapers(Long id) {
        Map<String, Paper> rows = new LinkedHashMap<>();
        db.query("""
                SELECT p.paper_no,p.title,p.decision,c.email FROM conf_paper p
                LEFT JOIN conf_paper_author a ON p.conference_id=a.conference_id AND p.paper_no=a.paper_no
                LEFT JOIN conf_contact_pool c ON a.contact_id=c.id AND EXISTS
                    (SELECT 1 FROM conf_member m WHERE m.conf_id=p.conference_id AND m.contact_id=c.id)
                WHERE p.conference_id=? ORDER BY p.paper_no,a.position_no
                """, rs -> {
            String number = rs.getString(1);
            rows.putIfAbsent(number, new Paper(number, rs.getString(2), rs.getString(3), new ArrayList<>()));
            if (rs.getString(4) != null) rows.get(number).authors().add(rs.getString(4).strip().toLowerCase(Locale.ROOT));
        }, id);
        return List.copyOf(rows.values());
    }

    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public List<Change> importRows(Long id, String actor, List<Paper> submitted, boolean confirm) {
        return importRows(id,actor,submitted,confirm,null,null);
    }

    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public List<Change> importRows(Long id,String actor,List<Paper> submitted,boolean confirm,String source,Integer version) {
        authorize(id, actor, confirm, true);
        if (version!=null && version!=ResultBatches.version(db,id)) throw new ClientException("名单已变化，请刷新后重新预览");
        Map<String, Long> contacts = new HashMap<>();
        db.query("""
                SELECT DISTINCT c.id,c.email FROM conf_member m JOIN conf_contact_pool c ON c.id=m.contact_id
                WHERE m.conf_id=?
                """, rs -> {
            contacts.merge(rs.getString(2).strip().toLowerCase(Locale.ROOT), rs.getLong(1), (a,b) -> 0L);
        }, id);
        var existing = readPapers(id).stream().collect(Collectors.toMap(Paper::number, Function.identity()));
        Set<String> seen = new HashSet<>();
        var changes = submitted.stream().map(PaperLedger::normalize)
                .map(p -> new Change(p, seen.add(p.number()) ? classify(p, existing, contacts) : "批次内编号重复"))
                .toList();
        if (!confirm) return changes;
        if (changes.stream().anyMatch(c -> !Set.of("新增", "已存在", "补录决议").contains(c.status()))) {
            throw new ClientException("导入存在冲突，请重新预览并修正");
        }
        var delta = changes.stream().filter(c -> !"已存在".equals(c.status())).map(c -> {
            var previous = existing.get(c.paper().number());
            return new ResultBatches.Delta(c.paper().number(),previous==null ? null : previous.decision(),c.paper().decision());
        }).toList();
        if (delta.isEmpty()) return changes;
        ResultBatches.baseline(db,id,actor);
        for (Change change : changes) {
            Paper p = change.paper();
            if ("补录决议".equals(change.status())) {
                int updated = db.update("""
                        UPDATE conf_paper SET decision=?,imported_by=?
                        WHERE conference_id=? AND paper_no=? AND decision='PENDING'
                        """,p.decision(),actor,id,p.number());
                if (updated != 1) throw new ClientException("决议已变更，请重新预览");
                continue;
            }
            if (!"新增".equals(change.status())) continue;
            db.update("INSERT INTO conf_paper (conference_id,paper_no,title,decision,imported_by) VALUES (?,?,?,?,?)",
                    id, p.number(), p.title(), p.decision(), actor);
            for (int i = 0; i < p.authors().size(); i++) {
                db.update("INSERT INTO conf_paper_author (conference_id,paper_no,position_no,contact_id) VALUES (?,?,?,?)",
                        id, p.number(), i + 1, contacts.get(p.authors().get(i)));
            }
        }
        ResultBatches.append(db,id,actor,source==null || source.isBlank() ? "外部导入" : source.strip(),delta);
        return changes;
    }
}
