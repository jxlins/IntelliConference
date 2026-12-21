package com.jxl.ai.intelliconf.core.data;

import com.jxl.ai.intelliconf.common.biz.user.UserContext;
import com.jxl.ai.intelliconf.common.convention.result.Result;
import com.jxl.ai.intelliconf.common.convention.result.Results;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class ShiftController {
    private final ShiftService shifts;

    @GetMapping("/onsite/mine")
    public Result<List<ShiftService.Shift>> mine() {
        return Results.success(shifts.mine(UserContext.getUserId()));
    }

    @GetMapping("/conferences/{id}/shifts/{shift}")
    public Result<ShiftService.Shift> detail(@PathVariable long id,@PathVariable long shift) {
        return Results.success(shifts.detail(id,shift,UserContext.getUserId()));
    }

    @GetMapping("/conferences/{id}/shifts")
    public Result<List<ShiftService.Shift>> roster(@PathVariable long id) {
        return Results.success(shifts.roster(id,UserContext.getUserId()));
    }

    @PostMapping("/conferences/{id}/shifts")
    public Result<Void> assign(@PathVariable long id,@Valid @RequestBody ShiftService.Assignment entry) {
        shifts.assign(id,UserContext.getUserId(),entry);
        return Results.success();
    }

    @PutMapping("/conferences/{id}/shifts/{shift}/revoke")
    public Result<Void> revoke(@PathVariable long id,@PathVariable long shift) {
        shifts.revoke(id,shift,UserContext.getUserId());
        return Results.success();
    }
}
