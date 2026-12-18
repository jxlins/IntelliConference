package com.jxl.ai.intelliconf.invitation;

import com.jxl.ai.intelliconf.tools.ToolRegistry;
import com.jxl.ai.intelliconf.tools.ToolExecution;
import com.jxl.ai.intelliconf.common.convention.result.Result;
import com.jxl.ai.intelliconf.common.convention.result.Results;
import com.jxl.ai.intelliconf.enums.ConferenceRole;
import com.jxl.ai.intelliconf.service.ConferencePermissionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

@RestController
@RequiredArgsConstructor
public class InvitationController {

    private final ToolRegistry tools;
    private final ToolExecution execution;
    private final InvitationGatewayService invitationGatewayService;
    private final InvitationRateLimiter invitationRateLimiter;
    private final ConferencePermissionService conferencePermissionService;

    @GetMapping("/api/conferences/{conferenceId}/invitation-config")
    public Result<InvitationConfigRespDTO> getConfig(@PathVariable Long conferenceId) {
        tools.requireEnabled(conferenceId, "INVITATION");
        conferencePermissionService.requireAtLeastRole(conferenceId, ConferenceRole.VIEWER);
        return Results.success(invitationGatewayService.getConfig(conferenceId));
    }

    @PutMapping("/api/conferences/{conferenceId}/invitation-config")
    public Result<InvitationConfigRespDTO> saveConfig(HttpServletRequest http, @PathVariable Long conferenceId,
                                                       @RequestBody InvitationConfigReqDTO request) {
        tools.requireEnabled(conferenceId, "INVITATION");
        conferencePermissionService.requireAtLeastRole(conferenceId, ConferenceRole.OPERATOR);
        return Results.success(execution.execute(conferenceId, ToolExecution.taskId(http), "INVITATION",
                http.getHeader("X-Request-Id"), ToolExecution.digest(request.getGeneratorConferenceId(), request.getEnabled()),
                () -> invitationGatewayService.saveConfig(conferenceId, request),
                saved -> new ToolExecution.Outcome("SUCCESS", "邀请函配置已保存，服务会议编号 " + saved.getGeneratorConferenceId())));
    }

    @PostMapping("/api/conferences/{conferenceId}/invitation-config/rotate-key")
    public Result<InvitationConfigRespDTO> rotateKey(@PathVariable Long conferenceId) {
        tools.requireEnabled(conferenceId, "INVITATION");
        conferencePermissionService.requireAtLeastRole(conferenceId, ConferenceRole.OPERATOR);
        return Results.success(invitationGatewayService.rotateKey(conferenceId));
    }

    @PostMapping("/api/conferences/{conferenceId}/invitation-config/test")
    public Result<InvitationEligibilityRespDTO> test(HttpServletRequest http, @PathVariable Long conferenceId,
                                                      @Valid @RequestBody InvitationLookupReqDTO request) {
        return Results.success(execution.execute(conferenceId, ToolExecution.taskId(http), "INVITATION",
                http.getHeader("X-Request-Id"), ToolExecution.digest(request.getAuthorName(),request.getPaperId()),
                () -> invitationGatewayService.testEligibility(conferenceId, request),
                result -> new ToolExecution.Outcome("SUCCESS",Boolean.TRUE.equals(result.getEligible())
                        ? "邀请资格核对通过" : "邀请资格未匹配")));
    }

    @PostMapping("/api/public/invitations/{conferenceId}/eligibility")
    public ResponseEntity<?> publicEligibility(@PathVariable Long conferenceId,
                                                @RequestHeader(value = "X-Invitation-Key", required = false) String apiKey,
                                                @RequestBody InvitationLookupReqDTO request,
                                                HttpServletRequest servletRequest) {
        if (!invitationRateLimiter.tryAcquire(rateKey(conferenceId, servletRequest))) {
            return error(HttpStatus.TOO_MANY_REQUESTS, "请求过于频繁，请稍后再试");
        }
        try {
            return ResponseEntity.ok(Results.success(
                    invitationGatewayService.publicEligibility(conferenceId, apiKey, request)));
        } catch (InvitationGatewayException ex) {
            return error(ex.getStatus(), ex.getMessage());
        }
    }

    @PostMapping("/api/public/invitations/{conferenceId}/pdf")
    public ResponseEntity<?> publicPdf(@PathVariable Long conferenceId,
                                        @RequestHeader(value = "X-Invitation-Key", required = false) String apiKey,
                                        @RequestBody InvitationLookupReqDTO request,
                                        HttpServletRequest servletRequest) {
        if (!invitationRateLimiter.tryAcquire(rateKey(conferenceId, servletRequest))) {
            return error(HttpStatus.TOO_MANY_REQUESTS, "请求过于频繁，请稍后再试");
        }
        try {
            byte[] pdf = invitationGatewayService.publicPdf(conferenceId, apiKey, request);
            String safePaperId = request.getPaperId().trim().replaceAll("[^A-Za-z0-9._-]", "_");
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .contentType(MediaType.APPLICATION_PDF)
                    .contentLength(pdf.length)
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                            .filename("invitation-" + safePaperId + ".pdf", StandardCharsets.UTF_8)
                            .build().toString())
                    .body(pdf);
        } catch (InvitationGatewayException ex) {
            return error(ex.getStatus(), ex.getMessage());
        }
    }

    private ResponseEntity<Result<Void>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Results.failure("INVITATION_GATEWAY_ERROR", message));
    }

    private String rateKey(Long conferenceId, HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        String ip = forwarded == null || forwarded.isBlank()
                ? request.getRemoteAddr() : forwarded.split(",", 2)[0].trim();
        return conferenceId + ":" + ip;
    }
}
