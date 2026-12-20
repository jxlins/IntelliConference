package com.jxl.ai.intelliconf.core.workflow;

import com.jxl.ai.intelliconf.common.biz.user.UserContext;
import com.jxl.ai.intelliconf.common.convention.result.Result;
import com.jxl.ai.intelliconf.common.convention.result.Results;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/conferences/{conferenceId}/subtasks")
public class CollaborationController {
    private final Collaboration collaboration;

    @GetMapping
    public Result<Collaboration.Board> board(@PathVariable Long conferenceId,@RequestParam(required=false) Long taskId) {
        return Results.success(collaboration.board(conferenceId,taskId,UserContext.getUserId()));
    }

    @PostMapping("/{taskId}")
    public Result<Void> change(@PathVariable Long conferenceId,@PathVariable Long taskId,
                               @Valid @RequestBody Collaboration.Command command) {
        collaboration.change(conferenceId,taskId,UserContext.getUserId(),command);
        return Results.success();
    }
}
