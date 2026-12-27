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
    private final ResultBatches results;
    private final PaperExceptions exceptions;

    @PostMapping("/exceptions")
    public Result<Void> exception(@PathVariable Long conferenceId,@Valid @RequestBody PaperExceptions.Command command) {
        exceptions.change(conferenceId,UserContext.getUserId(),command);
        return Results.success();
    }

    @PostMapping("/sign")
    public Result<Void> sign(@PathVariable Long conferenceId,@Valid @RequestBody ResultBatches.Sign input) {
        results.sign(conferenceId,UserContext.getUserId(),input);
        return Results.success();
    }

    @GetMapping("/withdraw-impact")
    public Result<ResultBatches.Impact> impact(@PathVariable Long conferenceId,@RequestParam String number) {
        return Results.success(results.impact(conferenceId,UserContext.getUserId(),number));
    }

    @PostMapping("/withdraw")
    public Result<Void> withdraw(@PathVariable Long conferenceId,@Valid @RequestBody ResultBatches.Withdraw input) {
        results.withdraw(conferenceId,UserContext.getUserId(),input);
        return Results.success();
    }

    @GetMapping("/progress")
    public Result<PaperProgress.View> progress(@PathVariable Long conferenceId) {
        return Results.success(progress.view(conferenceId, UserContext.getUserId()));
    }

    @PostMapping("/progress")
    public Result<Void> record(@PathVariable Long conferenceId, @Valid @RequestBody PaperProgress.Update update) {
        progress.record(conferenceId, UserContext.getUserId(), update);
        return Results.success();
    }
    public record Batch(@NotEmpty @Size(max=500) List<@NotNull @Valid Paper> rows,
                        @Size(max=200) String source,@PositiveOrZero Integer version) {}

    @GetMapping
    public Result<List<PaperLedger.Paper>> list(@PathVariable Long conferenceId) {
        return Results.success(ledger.list(conferenceId, UserContext.getUserId()));
    }

    @PostMapping("/preview")
    public Result<List<PaperLedger.Change>> preview(@PathVariable Long conferenceId, @Valid @RequestBody Batch batch) {
        return Results.success(ledger.importRows(conferenceId, UserContext.getUserId(), batch.rows(), false,batch.source(),batch.version()));
    }

    @PostMapping("/confirm")
    public Result<List<PaperLedger.Change>> confirm(@PathVariable Long conferenceId, @Valid @RequestBody Batch batch) {
        return Results.success(ledger.importRows(conferenceId, UserContext.getUserId(), batch.rows(), true,batch.source(),batch.version()));
    }
}
