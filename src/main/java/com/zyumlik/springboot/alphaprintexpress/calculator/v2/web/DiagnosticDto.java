package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.PriceBasis;

import java.util.Map;

public record DiagnosticDto(String code, Level level, Stage stage, String field, PriceBasis priceBasis,
                            Map<Parameter, String> parameters, String message) {
    public DiagnosticDto {
        parameters = Map.copyOf(parameters);
    }

    public enum Level { ERROR, WARNING }
    public enum Stage { REQUEST, ACCESS, TECHNOLOGY, PLANNING, PRICING, MASS, SERVER }

    /** Only approved public values may be projected into diagnostic parameters. */
    public enum Parameter { LIMIT, ASSUMED_WIDTH_MM, ACTUAL_WIDTH_MM, TIER_MINIMUM_SHEETS }
}
