package com.jxl.ai.intelliconf.core.data;

import com.jxl.ai.intelliconf.common.biz.user.UserContext;
import com.jxl.ai.intelliconf.common.convention.result.Result;
import com.jxl.ai.intelliconf.common.convention.result.Results;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/conferences/{id}/shifts/{shift}/field")
public class FieldController {
    private final FieldService service;
    public record Action(@NotBlank String action,String note) {}

    @GetMapping
    public Result<FieldService.Board> board(@PathVariable long id,@PathVariable long shift) {
        return Results.success(service.board(id,shift,UserContext.getUserId()));
    }

    @PostMapping
    public Result<Void> post(@PathVariable long id,@PathVariable long shift,@Valid @RequestBody FieldService.Entry entry) {
        service.post(id,shift,UserContext.getUserId(),entry);
        return Results.success();
    }

    @PostMapping("/{event}")
    public Result<Void> act(@PathVariable long id,@PathVariable long shift,@PathVariable long event,
                            @Valid @RequestBody Action command) {
        service.act(id,shift,UserContext.getUserId(),event,command.action(),command.note());
        return Results.success();
    }
}
