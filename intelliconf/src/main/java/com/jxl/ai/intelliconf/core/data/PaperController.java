package com.jxl.ai.intelliconf.core.data;

import com.jxl.ai.intelliconf.common.biz.user.UserContext;
import com.jxl.ai.intelliconf.common.convention.result.Result;
import com.jxl.ai.intelliconf.common.convention.result.Results;
import com.jxl.ai.intelliconf.core.data.PaperLedger.Paper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/conferences/{conferenceId}/papers")
public class PaperController {
    private final PaperLedger ledger;
    private final PaperProgress progress;

    @GetMapping("/progress")
    public Result<PaperProgress.View> progress(@PathVariable Long conferenceId) {
        return Results.success(progress.view(conferenceId, UserContext.getUserId()));
    }

    @PostMapping("/progress")
    public Result<Void> record(@PathVariable Long conferenceId, @Valid @RequestBody PaperProgress.Update update) {
        progress.record(conferenceId, UserContext.getUserId(), update);
        return Results.success();
    }
    public record Batch(@NotEmpty @Size(max=500) List<@NotNull @Valid Paper> rows) {}

    @GetMapping
    public Result<List<PaperLedger.Paper>> list(@PathVariable Long conferenceId) {
        return Results.success(ledger.list(conferenceId, UserContext.getUserId()));
    }

    @PostMapping("/preview")
    public Result<List<PaperLedger.Change>> preview(@PathVariable Long conferenceId, @Valid @RequestBody Batch batch) {
        return Results.success(ledger.importRows(conferenceId, UserContext.getUserId(), batch.rows(), false));
    }

    @PostMapping("/confirm")
    public Result<List<PaperLedger.Change>> confirm(@PathVariable Long conferenceId, @Valid @RequestBody Batch batch) {
        return Results.success(ledger.importRows(conferenceId, UserContext.getUserId(), batch.rows(), true));
    }
}
