package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import java.util.List;
import java.util.Map;

public final class CalculationRequestException extends RuntimeException {
    private final ApiProblemDto problem;

    static CalculationRequestException invalid(String field, String message) {
        return new CalculationRequestException(ApiProblemDto.Code.INVALID_REQUEST, field, Map.of(), message);
    }

    static CalculationRequestException limit(String field, int maximum) {
        return new CalculationRequestException(ApiProblemDto.Code.JSON_LIMIT_EXCEEDED, field,
                Map.of(DiagnosticDto.Parameter.LIMIT, Integer.toString(maximum)),
                "Превышено техническое ограничение JSON.");
    }

    CalculationRequestException(ApiProblemDto.Code code, String field, Map<DiagnosticDto.Parameter, String> parameters,
                                String message) {
        super(message);
        problem = new ApiProblemDto(code, List.of(new DiagnosticDto(code.name(), DiagnosticDto.Level.ERROR,
                DiagnosticDto.Stage.REQUEST, field, null, parameters, message)));
    }

    public ApiProblemDto problem() {
        return problem;
    }
}
