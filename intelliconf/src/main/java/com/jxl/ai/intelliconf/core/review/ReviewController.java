package com.jxl.ai.intelliconf.core.review;

import com.jxl.ai.intelliconf.common.biz.user.UserContext;
import com.jxl.ai.intelliconf.common.convention.result.Result;
import com.jxl.ai.intelliconf.common.convention.result.Results;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/conferences/{id}/reviews")
public class ReviewController {
    private final ReviewService service;

    @GetMapping
    public Result<ReviewService.Board> board(@PathVariable long id) {
        return Results.success(service.board(id, UserContext.getUserId()));
    }

    @PostMapping("/decisions")
    public Result<Void> decide(@PathVariable long id, @RequestBody @Valid ReviewService.DecisionAction command) {
        service.decide(id, UserContext.getUserId(), command);
        return Results.success();
    }

    @PostMapping("/assignments")
    public Result<Void> change(@PathVariable long id, @RequestBody @Valid ReviewService.Change change) {
        service.change(id, UserContext.getUserId(), change);
        return Results.success();
    }
}
