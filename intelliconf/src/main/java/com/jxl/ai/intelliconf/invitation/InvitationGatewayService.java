package com.jxl.ai.intelliconf.invitation;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

@Slf4j
@Service
public class InvitationGatewayService {

    private static final int MAX_PDF_BYTES = 20 * 1024 * 1024;
    private final ConferenceInvitationConfigMapper configMapper;
    private final InvitationGatewayProperties properties;
    private final RestTemplate restTemplate;
    private final SecureRandom secureRandom = new SecureRandom();

    public InvitationGatewayService(ConferenceInvitationConfigMapper configMapper,
                                    InvitationGatewayProperties properties) {
        this.configMapper = configMapper;
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.getConnectTimeoutMs());
        factory.setReadTimeout(properties.getReadTimeoutMs());
        this.restTemplate = new RestTemplate(factory);
    }

    public InvitationConfigRespDTO getConfig(Long conferenceId) {
        ConferenceInvitationConfigDO config = findConfig(conferenceId);
        return toResponse(conferenceId, config);
    }

    public InvitationConfigRespDTO saveConfig(Long conferenceId, InvitationConfigReqDTO request) {
        if (request.getGeneratorConferenceId() == null || request.getGeneratorConferenceId() <= 0) {
            throw new ClientException("邀请函服务会议ID必须大于0");
        }
        ConferenceInvitationConfigDO config = findConfig(conferenceId);
        if (config == null) {
            config = new ConferenceInvitationConfigDO();
            config.setConferenceId(conferenceId);
            config.setPublicApiKey(generateApiKey());
            config.setDelFlag(0);
        }
        config.setGeneratorConferenceId(request.getGeneratorConferenceId());
        config.setEnabled(Boolean.TRUE.equals(request.getEnabled()) ? 1 : 0);
        if (config.getId() == null) {
            configMapper.insert(config);
        } else {
            configMapper.updateById(config);
        }
        return toResponse(conferenceId, config);
    }

    public InvitationConfigRespDTO rotateKey(Long conferenceId) {
        ConferenceInvitationConfigDO config = requireConfig(conferenceId, false);
        config.setPublicApiKey(generateApiKey());
        configMapper.updateById(config);
        return toResponse(conferenceId, config);
    }

    public InvitationEligibilityRespDTO publicEligibility(Long conferenceId, String apiKey,
                                                           InvitationLookupReqDTO request) {
        validateLookup(request);
        ConferenceInvitationConfigDO config = requirePublicConfig(conferenceId, apiKey);
        return lookup(config, request);
    }

    public byte[] publicPdf(Long conferenceId, String apiKey, InvitationLookupReqDTO request) {
        validateLookup(request);
        ConferenceInvitationConfigDO config = requirePublicConfig(conferenceId, apiKey);
        return generatePdf(config, request);
    }

    public InvitationEligibilityRespDTO testEligibility(Long conferenceId, InvitationLookupReqDTO request) {
        validateLookup(request);
        return lookup(requireConfig(conferenceId, false), request);
    }

    private InvitationEligibilityRespDTO lookup(ConferenceInvitationConfigDO config,
                                                 InvitationLookupReqDTO request) {
        JSONObject response = postJson("/api/eligibility", config, request, JSONObject.class);
        return InvitationEligibilityRespDTO.builder()
                .eligible(response.getBooleanValue("eligible"))
                .paperId(response.getString("paper_number"))
                .paperTitle(response.getString("paper_title"))
                .build();
    }

    private byte[] generatePdf(ConferenceInvitationConfigDO config, InvitationLookupReqDTO request) {
        ResponseEntity<byte[]> response = exchange("/api/generate", config, request, byte[].class);
        MediaType contentType = response.getHeaders().getContentType();
        byte[] body = response.getBody();
        if (contentType == null || !MediaType.APPLICATION_PDF.isCompatibleWith(contentType)
                || body == null || body.length < 5 || body.length > MAX_PDF_BYTES
                || body[0] != '%' || body[1] != 'P' || body[2] != 'D' || body[3] != 'F') {
            throw new InvitationGatewayException(HttpStatus.BAD_GATEWAY, "邀请函服务未返回有效PDF");
        }
        return body;
    }

    private <T> T postJson(String path, ConferenceInvitationConfigDO config,
                           InvitationLookupReqDTO request, Class<T> responseType) {
        T body = exchange(path, config, request, responseType).getBody();
        if (body == null) {
            throw new InvitationGatewayException(HttpStatus.BAD_GATEWAY, "邀请函服务返回空响应");
        }
        return body;
    }

    private <T> ResponseEntity<T> exchange(String path, ConferenceInvitationConfigDO config,
                                           InvitationLookupReqDTO request, Class<T> responseType) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("conference_id", config.getGeneratorConferenceId());
        payload.put("name", request.getAuthorName().trim());
        payload.put("paper_number", request.getPaperId().trim());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        try {
            return restTemplate.exchange(baseUrl() + path, HttpMethod.POST,
                    new HttpEntity<>(payload, headers), responseType);
        } catch (RestClientResponseException ex) {
            String message = upstreamMessage(ex.getResponseBodyAsString());
            throw new InvitationGatewayException(ex.getStatusCode().is4xxClientError()
                    ? HttpStatus.BAD_REQUEST : HttpStatus.BAD_GATEWAY, message);
        } catch (Exception ex) {
            log.warn("Invitation service unavailable: {}", ex.getMessage());
            throw new InvitationGatewayException(HttpStatus.BAD_GATEWAY, "邀请函服务暂不可用");
        }
    }

    private String upstreamMessage(String body) {
        try {
            String message = JSON.parseObject(body).getString("error");
            return StringUtils.hasText(message) ? message : "邀请函生成失败";
        } catch (Exception ignored) {
            return "邀请函生成失败";
        }
    }

    private ConferenceInvitationConfigDO findConfig(Long conferenceId) {
        return configMapper.selectOne(Wrappers.<ConferenceInvitationConfigDO>lambdaQuery()
                .eq(ConferenceInvitationConfigDO::getConferenceId, conferenceId)
                .ne(ConferenceInvitationConfigDO::getDelFlag, 1)
                .last("LIMIT 1"));
    }

    private ConferenceInvitationConfigDO requireConfig(Long conferenceId, boolean enabled) {
        ConferenceInvitationConfigDO config = findConfig(conferenceId);
        if (config == null || config.getGeneratorConferenceId() == null) {
            throw new InvitationGatewayException(HttpStatus.NOT_FOUND, "会议尚未配置邀请函服务");
        }
        if (enabled && !Integer.valueOf(1).equals(config.getEnabled())) {
            throw new InvitationGatewayException(HttpStatus.NOT_FOUND, "邀请函获取功能尚未开放");
        }
        return config;
    }

    private ConferenceInvitationConfigDO requirePublicConfig(Long conferenceId, String apiKey) {
        ConferenceInvitationConfigDO config = requireConfig(conferenceId, true);
        if (!StringUtils.hasText(apiKey) || !secureEquals(config.getPublicApiKey(), apiKey.trim())) {
            throw new InvitationGatewayException(HttpStatus.UNAUTHORIZED, "邀请函接口密钥无效");
        }
        return config;
    }

    private boolean secureEquals(String expected, String actual) {
        if (!StringUtils.hasText(expected)) return false;
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), actual.getBytes(StandardCharsets.UTF_8));
    }

    private String generateApiKey() {
        byte[] bytes = new byte[24];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private void validateLookup(InvitationLookupReqDTO request) {
        if (request == null || !StringUtils.hasText(request.getAuthorName())
                || !StringUtils.hasText(request.getPaperId())) {
            throw new InvitationGatewayException(HttpStatus.BAD_REQUEST, "作者名和文章ID不能为空");
        }
        if (request.getAuthorName().trim().length() > 100 || request.getPaperId().trim().length() > 100) {
            throw new InvitationGatewayException(HttpStatus.BAD_REQUEST, "作者名或文章ID过长");
        }
    }

    private String baseUrl() {
        String value = properties.getBaseUrl();
        return value != null && value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private InvitationConfigRespDTO toResponse(Long conferenceId, ConferenceInvitationConfigDO config) {
        return InvitationConfigRespDTO.builder()
                .conferenceId(conferenceId)
                .generatorConferenceId(config == null ? conferenceId : config.getGeneratorConferenceId())
                .enabled(config != null && Integer.valueOf(1).equals(config.getEnabled()))
                .publicApiKey(config == null ? null : config.getPublicApiKey())
                .adminUrl(properties.getAdminUrl())
                .publicApiBaseUrl(properties.getPublicApiBaseUrl())
                .eligibilityPath("/api/public/invitations/" + conferenceId + "/eligibility")
                .pdfPath("/api/public/invitations/" + conferenceId + "/pdf")
                .build();
    }
}
