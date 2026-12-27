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
@RequestMapping("/api/conferences/{id}/operations")
public class OperationsController {
    private final Operations service;
    private final DeliveryReview delivery;

    @GetMapping("/delivery")
    public Result<List<DeliveryReview.Check>> delivery(@PathVariable Long id) {
        return Results.success(delivery.list(id,UserContext.getUserId()));
    }

    @GetMapping
    public Result<List<Operations.Entry>> list(@PathVariable Long id) {
        return Results.success(service.list(id,UserContext.getUserId()));
    }

    @PostMapping
    public Result<Void> save(@PathVariable Long id,@RequestBody @Valid Operations.Entry row) {
        service.save(id,UserContext.getUserId(),row);
        return Results.success();
    }
}
