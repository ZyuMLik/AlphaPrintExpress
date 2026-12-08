package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculateOrderResult;

import java.util.List;
import java.util.Objects;

public record ApiProblemDto(Code code, List<DiagnosticDto> diagnostics) {
    public ApiProblemDto {
        Objects.requireNonNull(code, "code");
        diagnostics = List.copyOf(diagnostics);
    }

    @JsonProperty("status")
    public int status() {
        return code.status;
    }

    public enum Code {
        INVALID_JSON(400), JSON_LIMIT_EXCEEDED(400), INVALID_REQUEST(400),
        ACCESS_DENIED(403), CSRF_DENIED(403), PAYLOAD_TOO_LARGE(413),
        UNSUPPORTED_MEDIA_TYPE(415), UNSUPPORTED_CONTENT_ENCODING(415),
        INVALID_COMMAND(422), RATE_LIMITED(429), CONTEXT_UNAVAILABLE(503), INTERNAL_ERROR(500);

        private final int status;

        Code(int status) {
            this.status = status;
        }

        public static Code forRejection(CalculateOrderResult.Reason reason) {
            return switch (reason) {
                case INVALID_INPUT -> INVALID_COMMAND;
                case ACCESS_DENIED -> ACCESS_DENIED;
                case TECHNOLOGY_UNAVAILABLE, PAPER_PROFILE_UNAVAILABLE -> CONTEXT_UNAVAILABLE;
                case ACTIVE_TRANSACTION -> INTERNAL_ERROR;
            };
        }
    }
}
