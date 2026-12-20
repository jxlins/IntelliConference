package com.jxl.ai.intelliconf.core.workflow;

import com.jxl.ai.intelliconf.common.biz.user.UserContext;
import com.jxl.ai.intelliconf.common.convention.result.Result;
import com.jxl.ai.intelliconf.common.convention.result.Results;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/conferences/{conferenceId}/tasks/{taskId}/handoff")
public class ReviewController {
    private final ReviewFlow flow;

    @GetMapping
    public Result<ReviewFlow.Board> board(@PathVariable long conferenceId,@PathVariable long taskId) {
        return Results.success(flow.board(conferenceId,taskId,UserContext.getUserId()));
    }

    @PutMapping("/reviewer")
    public Result<Void> designate(@PathVariable long conferenceId,@PathVariable long taskId,
                                  @RequestParam long reviewer) {
        flow.designate(conferenceId,taskId,UserContext.getUserId(),reviewer==0 ? null : reviewer);
        return Results.success();
    }

    @PostMapping("/receive")
    public Result<Void> receive(@PathVariable long conferenceId,@PathVariable long taskId,
                                @RequestParam long source,@RequestParam int revision) {
        flow.receive(conferenceId,taskId,UserContext.getUserId(),source,revision);
        return Results.success();
    }
}
