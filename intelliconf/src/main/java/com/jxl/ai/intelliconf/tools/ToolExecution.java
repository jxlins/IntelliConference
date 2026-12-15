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
        if (!id.matches("[1-9][0-9]{0,17}")) throw new ClientException("任务编号格式错误");
        return Long.valueOf(id);
    }

    static String key(String value) {
        if (value == null) return UUID.randomUUID().toString();
        if (!value.matches("[a-zA-Z0-9_-]{16,64}")) throw new ClientException("请求编号格式错误");
        return value;
    }

    // Commit the unique reservation before invoking a non-transactional side effect.
    public <T> T execute(Long conference, Long task, String code, String requestId, String fingerprint,
                         Supplier<T> action, Function<T, Outcome> describe) {
        String actor = UserContext.getUserId();
        registry.open(conference, actor, task, code);
        String request = key(requestId);
        try {
            db.update("""
                    INSERT INTO conf_tool_run(conference_id,task_id,actor,tool_code,request_id,input_digest)
                    VALUES (?,?,?,?,?,?)
                    """, conference, task, actor, code, request, fingerprint);
        } catch (DuplicateKeyException ex) {
            throw new ClientException("该请求已经受理，请查看工具执行记录，勿重复操作");
        }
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
                UPDATE conf_tool_run SET state=?,summary=?,finished_at=CURRENT_TIMESTAMP(3)
                WHERE conference_id=? AND tool_code=? AND request_id=? AND state='RUNNING'
                """, outcome.state(), outcome.summary(), conference, code, request);
    }

    public List<Run> recent(Long conference, Long task) {
        return db.query("""
                SELECT id,task_id,tool_code,actor,state,summary,created_at FROM conf_tool_run
                WHERE conference_id=? AND (? IS NULL OR task_id=?) ORDER BY id DESC LIMIT 20
                """, (rs, i) -> new Run(rs.getLong(1), rs.getObject(2, Long.class), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7)), conference, task, task);
    }
}
