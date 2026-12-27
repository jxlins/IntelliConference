package com.jxl.ai.intelliconf.core.data;

import com.jxl.ai.intelliconf.common.biz.user.UserContext;
import com.jxl.ai.intelliconf.common.convention.result.Result;
import com.jxl.ai.intelliconf.common.convention.result.Results;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/conferences/{id}/program")
public class ProgramController {
    private final ProgramService program;
    @PostMapping("/presenter")
    public Result<Void> presenter(@PathVariable long id,@Valid @RequestBody ProgramService.Presenter entry) {
        program.confirm(id,UserContext.getUserId(),entry);
        return Results.success();
    }
    @GetMapping
    public Result<ProgramService.Agenda> agenda(@PathVariable long id) {
        return Results.success(program.get(id,UserContext.getUserId()));
    }

    @PostMapping
    public Result<Void> save(@PathVariable long id,@RequestBody @Valid ProgramService.Slot slot) {
        program.save(id,UserContext.getUserId(),slot);
        return Results.success();
    }
}
