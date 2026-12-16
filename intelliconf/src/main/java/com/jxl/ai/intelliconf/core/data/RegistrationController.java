package com.jxl.ai.intelliconf.core.data;

import com.jxl.ai.intelliconf.common.biz.user.UserContext;
import com.jxl.ai.intelliconf.common.convention.result.Result;
import com.jxl.ai.intelliconf.common.convention.result.Results;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/conferences/{id}/registration")
public class RegistrationController {
    private final RegistrationService registrations;

    @GetMapping
    public Result<RegistrationService.Ledger> list(@PathVariable long id) {
        return Results.success(registrations.ledger(id,UserContext.getUserId()));
    }

    @PostMapping
    public Result<Void> save(@PathVariable long id,@Valid @RequestBody RegistrationService.Registration entry) {
        registrations.save(id,UserContext.getUserId(),entry);
        return Results.success();
    }

    @PostMapping("/check-in")
    public Result<Void> checkIn(@PathVariable long id,@RequestParam String email) {
        registrations.checkIn(id,UserContext.getUserId(),email);
        return Results.success();
    }
}
