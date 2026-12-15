package com.jxl.ai.intelliconf.tools;

import com.jxl.ai.intelliconf.common.biz.user.UserContext;
import com.jxl.ai.intelliconf.common.convention.result.Result;
import com.jxl.ai.intelliconf.common.convention.result.Results;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/conferences/{conferenceId}/tools")
public class ToolController {
    private final ToolRegistry registry;
    private final ToolExecution execution;
    private final com.jxl.ai.intelliconf.service.ConferenceMemberRoleService members;

    @GetMapping("/runs")
    public Result<List<ToolExecution.Run>> recent(@PathVariable Long conferenceId,
                                                 @RequestParam(required = false) Long taskId) {
        members.requireOrganizer(conferenceId, UserContext.getUserId());
        return Results.success(execution.recent(conferenceId, taskId));
    }

    @GetMapping
    public Result<List<ToolRegistry.Tool>> list(@PathVariable Long conferenceId,
                                                @RequestParam(required = false) Long taskId) {
        return Results.success(registry.available(conferenceId, UserContext.getUserId(), taskId));
    }

    @PostMapping("/{code}/open")
    public Result<ToolRegistry.Launch> open(@PathVariable Long conferenceId, @PathVariable String code,
                                            @RequestParam(required = false) Long taskId) {
        return Results.success(registry.open(conferenceId, UserContext.getUserId(), taskId, code));
    }
}
