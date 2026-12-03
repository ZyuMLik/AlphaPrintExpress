package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.PriceBasis.PRODUCTION;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.DiagnosticDto.Level.ERROR;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.DiagnosticDto.Parameter.*;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.DiagnosticDto.Stage.PRICING;
import static org.junit.jupiter.api.Assertions.*;

class DiagnosticMapperTest {
    @Test
    void exposesOnlyKnownPublicFieldsAndValidatedParameters() {
        var unsafe = new CalculationIssue(CalculationIssue.Code.INVALID_RATE, Optional.of("internal.table"),
                Map.of("tier", "SELECT 1", "rateKey", "private row", "reason", "private exception"));
        var safe = new CalculationIssue(CalculationIssue.Code.MISSING_RATE, Optional.of("chroma.COLOR"),
                Map.of("tier", "25", "candidateKeys", "private row"));
        var mapped = DiagnosticMapper.issues(List.of(unsafe, safe), ERROR, PRICING, PRODUCTION);
        assertNull(mapped.get(0).field());
        assertTrue(mapped.get(0).parameters().isEmpty());
        assertFalse(mapped.get(0).message().contains("private"));
        assertEquals("chroma.COLOR", mapped.get(1).field());
        assertEquals(Map.of(TIER_MINIMUM_SHEETS, "25"), mapped.get(1).parameters());
        assertEquals(PRODUCTION, mapped.get(1).priceBasis());
    }

    @Test
    void plannerWarningOnlyProjectsNumericRollWidths() {
        var warning = DiagnosticMapper.rollWarning(new CalculationIssue(CalculationIssue.Code.COMMERCIAL_ASSUMPTION,
                Optional.of("lamination"), Map.of("assumedWidthMm", "330", "actualWidthMm", "internal",
                        "reason", "private material")));
        assertEquals(Map.of(ASSUMED_WIDTH_MM, "330"), warning.parameters());
        assertEquals(DiagnosticDto.Level.WARNING, warning.level());
        assertEquals(DiagnosticDto.Stage.PLANNING, warning.stage());
    }
}
