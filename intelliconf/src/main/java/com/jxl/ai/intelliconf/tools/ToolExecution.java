package com.jxl.ai.intelliconf.tools;

import com.jxl.ai.intelliconf.common.biz.user.UserContext;
import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

@Service
@RequiredArgsConstructor
public class ToolExecution {
    private final ToolRegistry registry;
    private final JdbcTemplate db;

    public record Outcome(String state, String summary) {}
    public record Run(long id, Long taskId, String code, String actor, String state, String summary, String createdAt) {}

    public static String digest(Object... parts) {
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            for (Object part : parts) {
                if (part == null) {
                    hash.update(ByteBuffer.allocate(4).putInt(-1).array());
                    continue;
                }
                byte[] bytes = part instanceof byte[] data ? data : String.valueOf(part).getBytes(StandardCharsets.UTF_8);
                hash.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
                hash.update(bytes);
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public static Long taskId(jakarta.servlet.http.HttpServletRequest http) {
        String id = http.getHeader("X-Task-Id");
        if (id == null) return null;
        return positiveId(id);
    }

    private static Long positiveId(String id) {
        if (id.matches("[1-9][0-9]{0,18}")) {
            try { return Long.valueOf(id); } catch (NumberFormatException ignored) { }
        }
        throw new ClientException("编号格式错误");
    }

    static String key(String value) {
        if (value == null) return UUID.randomUUID().toString();
        if (!value.matches("[a-zA-Z0-9_-]{16,64}")) throw new ClientException("请求编号格式错误");
        return value;
    }

    // The request stores only a material reference and a digest, never the PDF or recipient list.
    public <T> T controlled(jakarta.servlet.http.HttpServletRequest http, Long conference, String code,
                            String fingerprint, String description, Supplier<T> action, Function<T, Outcome> describe) {
        Long task = taskId(http);
        String actor = UserContext.getUserId();
        String intent = http.getHeader("X-Tool-Intent");
        if (intent == null && registry.owner(conference)) {
            return execute(conference,task,code,http.getHeader("X-Request-Id"),fingerprint,action,describe);
        }
        registry.open(conference,actor,task,code);
        if (task == null || registry.owner(conference)) throw new ClientException("需要当前负责人的任务授权");
        if ("REQUEST".equals(intent)) {
            String ref = http.getHeader("X-Review-Ref");
            if (ref == null || !ref.matches("[a-zA-Z0-9_-]{3,48}")) throw new ClientException("请填写核对材料编号");
            try {
                int created = db.update("""
                        INSERT INTO conf_tool_run(conference_id,task_id,actor,tool_code,request_id,input_digest,state,summary)
                        SELECT conference_id,id,?,?,?,?,'PENDING_APPROVAL',? FROM conf_task
                        WHERE conference_id=? AND id=? AND principal_user_id=? AND task_status IN ('NOT_STARTED','IN_PROGRESS','REJECTED')
                        """,actor,code,key(http.getHeader("X-Request-Id")),fingerprint,
                        "材料 "+ref+" · "+description+" · SHA256 "+fingerprint,conference,task,Long.valueOf(actor));
                if (created != 1) throw new ClientException("任务已变化，请刷新");
            } catch (DuplicateKeyException duplicate) {
                throw new ClientException("申请已提交，请查看执行记录");
            }
            return null;
        }
        String approval = http.getHeader("X-Approval-Id");
        if (!"EXECUTE".equals(intent) || approval == null) {
            throw new ClientException("请先提交材料并由会议创建者批准");
        }
        Long approvalId = positiveId(approval);
        // Consume exactly one approved version before calling the external service.
        int claimed = db.update("""
                UPDATE conf_tool_run r JOIN conf_task t ON t.conference_id=r.conference_id AND t.id=r.task_id
                JOIN conferences c ON c.id=t.conference_id
                SET r.state='RUNNING'
                WHERE r.id=? AND r.conference_id=? AND r.task_id=? AND r.actor=? AND r.tool_code=?
                  AND r.input_digest=? AND r.state='APPROVED' AND t.principal_user_id=?
                  AND t.task_status IN ('NOT_STARTED','IN_PROGRESS','REJECTED') AND c.del_flag=0
                  AND COALESCE(c.current_state,'')!='ARCHIVED'
                """, approvalId,conference,task,actor,code,fingerprint,Long.valueOf(actor));
        if (claimed != 1) throw new ClientException("审批未通过、已使用、已失效或材料与申请不一致");
        String request = db.queryForObject("SELECT request_id FROM conf_tool_run WHERE id=?",String.class,approvalId);
        return perform(conference,code,request,action,describe);
    }

    public void review(Long conference, Long task, long id, String code, boolean approve) {
        String reviewer = UserContext.getUserId();
        if (!registry.owner(conference) || task == null || !java.util.Set.of("MAIL","SEAL").contains(code)) {
            throw new ClientException("仅会议创建者可审核发信或用印");
        }
        registry.open(conference,reviewer,task,code);
        var applicants = db.queryForList("""
                SELECT actor FROM conf_tool_run WHERE id=? AND conference_id=? AND task_id=?
                  AND tool_code=? AND state='PENDING_APPROVAL'
                """,String.class,id,conference,task,code);
        if (applicants.isEmpty()) throw new ClientException("申请不存在或已处理");
        if (approve) registry.open(conference,applicants.get(0),task,code);
        int changed = db.update("""
                UPDATE conf_tool_run r JOIN conf_task t ON t.conference_id=r.conference_id AND t.id=r.task_id
                SET r.state=?,r.summary=CONCAT(r.summary,' · 审核人 ',?),r.finished_at=IF(?,NULL,CURRENT_TIMESTAMP(3))
                WHERE r.id=? AND r.conference_id=? AND r.task_id=? AND r.tool_code=? AND r.state='PENDING_APPROVAL'
                  AND r.actor<>? AND r.actor=CAST(t.principal_user_id AS CHAR)
                  AND t.task_status IN ('NOT_STARTED','IN_PROGRESS','REJECTED')
                """,approve ? "APPROVED" : "REJECTED",reviewer,approve,id,conference,task,code,reviewer);
        if (changed != 1) throw new ClientException("申请已处理或负责人已变化");
    }

    // Commit the unique reservation before invoking a non-transactional side effect.
    public <T> T execute(Long conference, Long task, String code, String requestId, String fingerprint,
                         Supplier<T> action, Function<T, Outcome> describe) {
        String actor = UserContext.getUserId();
        registry.open(conference, actor, task, code);
        if (task != null && ("MAIL".equals(code) || "SEAL".equals(code)) && !registry.owner(conference)) {
            throw new ClientException("请先提交审批");
        }
        String request = key(requestId);
        try {
            db.update("""
                    INSERT INTO conf_tool_run(conference_id,task_id,actor,tool_code,request_id,input_digest)
                    VALUES (?,?,?,?,?,?)
                    """, conference, task, actor, code, request, fingerprint);
        } catch (DuplicateKeyException ex) {
            throw new ClientException("该请求已经受理，请查看工具执行记录，勿重复操作");
        }
        return perform(conference,code,request,action,describe);
    }

    private <T> T perform(Long conference,String code,String request,Supplier<T> action,Function<T,Outcome> describe) {
        T result;
        try {
            result = action.get();
        } catch (RuntimeException failure) {
            finish(conference, code, request, new Outcome("FAILED", "执行异常，请先核对实际结果再决定是否重试"));
            throw failure;
        }
        finish(conference, code, request, describe.apply(result));
        return result;
    }

    private void finish(Long conference, String code, String request, Outcome outcome) {
        db.update("""
                UPDATE conf_tool_run SET state=?,summary=LEFT(CONCAT(IF(summary='', '', CONCAT(summary,' · ')),?),255),
                    finished_at=CURRENT_TIMESTAMP(3)
                WHERE conference_id=? AND tool_code=? AND request_id=? AND state='RUNNING'
                """, outcome.state(), outcome.summary(), conference, code, request);
    }

    public List<Run> recent(Long conference, Long task) {
        return recent(conference,task,null);
    }

    public List<Run> recent(Long conference, Long task, String actor) {
        return db.query("""
                SELECT id,task_id,tool_code,actor,state,summary,created_at FROM conf_tool_run
                WHERE conference_id=? AND (? IS NULL OR task_id=?) AND (? IS NULL OR actor=?)
                ORDER BY (state='PENDING_APPROVAL') DESC, IF(state='PENDING_APPROVAL',id,NULL) ASC, id DESC LIMIT 20
                """, (rs, i) -> new Run(rs.getLong(1), rs.getObject(2, Long.class), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7)), conference, task, task, actor, actor);
    }
}
