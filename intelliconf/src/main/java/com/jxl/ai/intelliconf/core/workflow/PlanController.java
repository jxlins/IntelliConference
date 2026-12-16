package com.jxl.ai.intelliconf.core.workflow;

import com.jxl.ai.intelliconf.common.biz.user.UserContext;
import com.jxl.ai.intelliconf.common.convention.result.Result;
import com.jxl.ai.intelliconf.common.convention.result.Results;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/conferences/{id}/plan")
public class PlanController {
    private final PlanService service;
    @GetMapping
    public Result<PlanService.Profile> get(@PathVariable long id) {
        return Results.success(service.get(id,UserContext.getUserId()));
    }
    @PostMapping("/preview")
    public Result<PlanService.Preview> preview(@PathVariable long id,@RequestBody PlanService.Profile profile) {
        return Results.success(service.preview(id,UserContext.getUserId(),profile));
    }
    @PostMapping("/apply")
    public Result<Void> apply(@PathVariable long id,@RequestBody PlanService.Profile profile) {
        service.apply(id,UserContext.getUserId(),profile);
        return Results.success();
    }
}
