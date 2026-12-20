package com.jxl.ai.intelliconf.core.workflow;

import com.jxl.ai.intelliconf.common.biz.user.UserContext;
import com.jxl.ai.intelliconf.common.convention.result.Result;
import com.jxl.ai.intelliconf.common.convention.result.Results;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/conferences/{conferenceId}/inbox")
public class InboxController {
    private final TaskInbox inbox;

    @GetMapping
    public Result<List<TaskInbox.Notice>> list(@PathVariable long conferenceId) {
        return Results.success(inbox.list(conferenceId,UserContext.getUserId()));
    }

    @PutMapping("/read")
    public Result<Void> read(@PathVariable long conferenceId,@RequestBody List<String> keys) {
        inbox.read(conferenceId,UserContext.getUserId(),keys);
        return Results.success();
    }

    @PostMapping("/remind/{taskId}")
    public Result<Boolean> remind(@PathVariable long conferenceId,@PathVariable long taskId,@RequestParam long assignee) {
        return Results.success(inbox.remind(conferenceId,taskId,UserContext.getUserId(),assignee));
    }
}
