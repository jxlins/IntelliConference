package com.jxl.ai.intelliconf.controller;

import com.jxl.ai.intelliconf.tools.ToolRegistry;
import com.jxl.ai.intelliconf.tools.ToolExecution;
import jakarta.servlet.http.HttpServletRequest;
import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.common.convention.result.Result;
import com.jxl.ai.intelliconf.common.convention.result.Results;
import com.jxl.ai.intelliconf.dto.req.BasicMailRecipientReqDTO;
import com.jxl.ai.intelliconf.dto.req.BasicMailSendReqDTO;
import com.jxl.ai.intelliconf.dto.resp.BasicMailSendRespDTO;
import com.jxl.ai.intelliconf.dto.resp.ContactDTO;
import com.jxl.ai.intelliconf.service.BasicMailSendService;
import com.jxl.ai.intelliconf.enums.ConferenceRole;
import com.jxl.ai.intelliconf.service.ConferencePermissionService;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequiredArgsConstructor
public class BasicMailController {

    private final ToolRegistry tools;
    private final ToolExecution execution;
    private final BasicMailSendService basicMailSendService;
    private final ConferencePermissionService conferencePermissionService;

    @PostMapping("/api/mail/basic-send")
    public Result<BasicMailSendRespDTO> sendBasicMail(HttpServletRequest http, @RequestBody BasicMailSendReqDTO reqDTO) {
        if (reqDTO == null) {
            throw new ClientException("请求参数不能为空");
        }
        if (!StringUtils.hasText(reqDTO.getSubject())) {
            throw new ClientException("邮件主题不能为空");
        }
        if (!StringUtils.hasText(reqDTO.getContentBody())) {
            throw new ClientException("邮件正文不能为空");
        }
        if (reqDTO.getConfId() == null) {
            throw new ClientException("会议ID不能为空");
        }
        if (CollectionUtils.isEmpty(reqDTO.getRecipients())) {
            throw new ClientException("请选择至少一个发送对象");
        }

        tools.requireEnabled(reqDTO.getConfId(), "MAIL");
        conferencePermissionService.requireAtLeastRole(reqDTO.getConfId(), ConferenceRole.OPERATOR);

        List<ContactDTO> recipients = reqDTO.getRecipients().stream()
                .filter(item -> item != null && StringUtils.hasText(item.getEmail()))
                .map(this::toContact)
                .collect(Collectors.toList());

        if (recipients.isEmpty()) {
            throw new ClientException("收件人邮箱不能为空");
        }

        BasicMailSendRespDTO result = execution.execute(reqDTO.getConfId(), ToolExecution.taskId(http), "MAIL",
                http.getHeader("X-Request-Id"), ToolExecution.digest(reqDTO.getSubject(), reqDTO.getContentBody(), recipients),
                () -> basicMailSendService.sendBatch(
                reqDTO.getConfId(),
                null,
                reqDTO.getSubject().trim(),
                reqDTO.getContentBody().trim(),
                recipients,
                false
        ), sent -> new ToolExecution.Outcome(sent.getFailCount() == 0 ? "SUCCESS" :
                sent.getSuccessCount() == 0 ? "FAILED" : "PARTIAL",
                "邮件发送成功 " + sent.getSuccessCount() + "，失败 " + sent.getFailCount()));
        return Results.success(result);
    }

    private ContactDTO toContact(BasicMailRecipientReqDTO req) {
        return ContactDTO.builder()
                .name(req.getName())
                .email(req.getEmail().trim())
                .build();
    }
}
