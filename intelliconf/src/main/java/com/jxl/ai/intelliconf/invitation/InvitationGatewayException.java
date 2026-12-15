package com.jxl.ai.intelliconf.invitation;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public class InvitationGatewayException extends RuntimeException {
    private final HttpStatus status;

    public InvitationGatewayException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }
}
