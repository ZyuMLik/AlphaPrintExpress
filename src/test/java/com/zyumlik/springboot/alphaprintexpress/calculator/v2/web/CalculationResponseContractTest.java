package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculateOrderResult;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CompatibilityProfile;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Cutting;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.PriceBasis.COMMERCIAL;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.PriceBasis.PRODUCTION;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationResponseDto.*;
import static org.junit.jupiter.api.Assertions.*;

class CalculationResponseContractTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void exposesBothBranchesCompactGeometryAndPublicDiagnosticsOnly() throws Exception {
        var order = new Order(OrderStatus.CALCULATED, new Dimensions("50", "90"), new Dimensions("324", "487"),
                60, CalculationRequestDto.Chroma.COLOR_ONE_SIDE, "2.5", ParameterSource.AUTOMATIC,
                ParameterSource.AUTOMATIC, Currency.RUB, LengthUnit.MM, MassUnit.G);
        var layout = new Layout(CoordinateSystem.PHYSICAL_SHEET, "24.5", "8.5", "92.5", "52.5",
                3, 9, "27", 3, CalculationRequestDto.Orientation.ROTATED_90, CalculationRequestDto.Orientation.AS_GIVEN);
        var lamination = new Lamination(CalculationRequestDto.Orientation.AS_GIVEN, "305",
                new CoverageBand(SheetAxis.X, "9.5", "305"));
        var detailed = new PriceDetails(Map.of(PrintSide.COLOR, 1), 1, "1", "0", "0", "0",
                Map.of(CalculationRequestDto.Operation.CUTTING, "0"), "0", "0.00", "0");
        var production = new Branch(PRODUCTION, PlanStatus.PLANNED, layout, lamination,
                new Price(PriceStatus.AVAILABLE, detailed, List.of()), List.of());
        var commercial = new Branch(COMMERCIAL, PlanStatus.NOT_APPLICABLE, null, null,
                new Price(PriceStatus.UNAVAILABLE, null, List.of()), List.of());
        var warning = new DiagnosticDto("COMMERCIAL_ASSUMPTION", DiagnosticDto.Level.WARNING, DiagnosticDto.Stage.PLANNING,
                "lamination", COMMERCIAL, Map.of(DiagnosticDto.Parameter.ASSUMED_WIDTH_MM, "330"), "Условная ширина.");
        var response = new CalculationResponseDto(order, production, commercial,
                new PriceSelection(PRODUCTION, true, false, "0"),
                new Mass(new Measurement(MassStatus.CONFIRMED, "81", List.of()),
                        new Measurement(MassStatus.ESTIMATED, "74.25", List.of()),
                        new Measurement(MassStatus.ESTIMATED, "155.25", List.of()), List.of()),
                List.of(warning));

        String encoded = json.writeValueAsString(response);
        var tree = json.readTree(encoded);
        assertEquals(6, tree.size());
        assertEquals("CALCULATED", tree.at("/order/status").textValue());
        assertEquals("RUB", tree.at("/order/currency").textValue());
        assertEquals("G", tree.at("/order/massUnit").textValue());
        assertEquals("MM", tree.at("/order/lengthUnit").textValue());
        assertTrue(tree.at("/order/quantity").isIntegralNumber());
        assertEquals("324", tree.at("/order/sheetMm/width").textValue());
        assertEquals("PHYSICAL_SHEET", tree.at("/production/layout/coordinates").textValue());
        assertEquals("24.5", tree.at("/production/layout/firstProductXMm").textValue());
        assertEquals("27", tree.at("/production/layout/capacity").textValue());
        assertEquals("AS_GIVEN", tree.at("/production/layout/feedOrientation").textValue());
        assertEquals("X", tree.at("/production/lamination/coverageBand/axis").textValue());
        assertEquals("9.5", tree.at("/production/lamination/coverageBand/startMm").textValue());
        assertEquals("AVAILABLE", tree.at("/production/price/status").textValue());
        assertEquals("0.00", tree.at("/production/price/details/pricePerProductRubles").textValue());
        assertEquals(1, tree.at("/production/price/details/printingMinimumSheets/COLOR").intValue());
        assertEquals("NOT_APPLICABLE", tree.at("/commercial/status").textValue());
        assertEquals("0", tree.at("/selection/selectedTotalRubles").textValue());
        assertEquals("ESTIMATED", tree.at("/mass/total/status").textValue());
        assertEquals("155.25", tree.at("/mass/total/grams").textValue());
        assertEquals("WARNING", tree.at("/diagnostics/0/level").textValue());
        assertEquals("330", tree.at("/diagnostics/0/parameters/ASSUMED_WIDTH_MM").textValue());
        for (String internal : List.of("PlanApproval", "Priced", "TariffSnapshot", "stackTrace", "rowKey",
                "productionMaterial", "exception", "positions")) {
            assertFalse(encoded.contains(internal), internal);
        }
    }

    @Test
    void partialResultDistinguishesAReferencePriceFromAnAvailableSelectionAndPreservesMassStatuses() throws Exception {
        var details = new PriceDetails(Map.of(), null, "1", "10", "0", "0", Map.of(), "10", "10", "10");
        var commercial = new Branch(COMMERCIAL, PlanStatus.PLANNED,
                new Layout(CoordinateSystem.PHYSICAL_SHEET, "0", "0", "52.5", "92.5", 1, 1, "1", 1,
                        CalculationRequestDto.Orientation.AS_GIVEN, CalculationRequestDto.Orientation.AS_GIVEN),
                null, new Price(PriceStatus.AVAILABLE, details, List.of()), List.of());

        var noPrice = new Price(PriceStatus.UNAVAILABLE, null, List.of());
        var unavailable = new Measurement(MassStatus.DATA_UNAVAILABLE, null, List.of("MISSING_PAPER_DENSITY"));
        var notApplicable = new Measurement(MassStatus.NOT_APPLICABLE, null, List.of());
        var invalid = new Measurement(MassStatus.INVALID_INPUT, null, List.of("INVALID_LAMINATE_DENSITY"));
        var response = new CalculationResponseDto(
                new Order(OrderStatus.CALCULATED, new Dimensions("50", "90"), new Dimensions("324", "487"), 1,
                        CalculationRequestDto.Chroma.COLOR_ONE_SIDE, "2.5", ParameterSource.AUTOMATIC,
                ParameterSource.AUTOMATIC, Currency.RUB, LengthUnit.MM, MassUnit.G),
                new Branch(PRODUCTION, PlanStatus.NO_PLAN, null, null, noPrice, List.of()), commercial,
                new PriceSelection(COMMERCIAL, false, false, null),
                new Mass(unavailable, invalid, invalid, List.of()), List.of());
        json.setSerializationInclusion(JsonInclude.Include.NON_NULL);
        var tree = json.readTree(json.writeValueAsString(response));
        assertEquals("NO_PLAN", tree.at("/production/status").textValue());
        assertEquals("UNAVAILABLE", tree.at("/production/price/status").textValue());
        assertEquals("10", tree.at("/commercial/price/details/totalRubles").textValue());
        assertFalse(tree.at("/selection/commercialSelectable").booleanValue());
        assertTrue(tree.at("/selection/selectedTotalRubles").isNull());
        assertEquals("DATA_UNAVAILABLE", tree.at("/mass/paper/status").textValue());
        assertEquals("INVALID_INPUT", tree.at("/mass/laminate/status").textValue());
        assertEquals("MISSING_PAPER_DENSITY", tree.at("/mass/paper/reasons/0").textValue());
        assertEquals("NOT_APPLICABLE", json.readTree(json.writeValueAsString(notApplicable)).get("status").textValue());
        assertThrows(IllegalArgumentException.class, () -> new Measurement(MassStatus.DATA_UNAVAILABLE, "0", List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Price(PriceStatus.UNAVAILABLE, details, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new PriceSelection(COMMERCIAL, true, false, "0"));
    }

    @Test
    void distinguishesNoPrintingFromAPrintedOrderWithZeroOrMissingRates() throws Exception {
        var dimensions = new Dimensions("50", "90");
        var unprinted = new Order(OrderStatus.CALCULATED, dimensions, dimensions, 1,
                CalculationRequestDto.Chroma.NO_PRINTING, "2.5", ParameterSource.AUTOMATIC,
                ParameterSource.AUTOMATIC, Currency.RUB, LengthUnit.MM, MassUnit.G);
        var printed = new Order(OrderStatus.CALCULATED, dimensions, dimensions, 1,
                CalculationRequestDto.Chroma.COLOR_ONE_SIDE, "2.5", ParameterSource.AUTOMATIC,
                ParameterSource.AUTOMATIC, Currency.RUB, LengthUnit.MM, MassUnit.G);
        var unprintedDetails = new PriceDetails(Map.of(), null, "1", "10", "0", "0", Map.of(), "10", "10", "10");
        var freePrintDetails = new PriceDetails(Map.of(PrintSide.COLOR, 1), null, "1", "10", "0", "0",
                Map.of(), "10", "10", "10");
        var missing = new DiagnosticDto("MISSING_RATE", DiagnosticDto.Level.ERROR, DiagnosticDto.Stage.PRICING,
                "chroma.COLOR", PRODUCTION, Map.of(), "Ставка печати отсутствует.");
        assertEquals("0+0", json.valueToTree(unprinted).get("chroma").textValue());
        assertEquals("4+0", json.valueToTree(printed).get("chroma").textValue());
        assertTrue(json.valueToTree(unprintedDetails).at("/printingMinimumSheets").isEmpty());
        assertEquals("0", json.valueToTree(unprintedDetails).at("/printingRubles").textValue());
        assertEquals("0", json.valueToTree(freePrintDetails).at("/printingRubles").textValue());
        assertEquals(1, json.valueToTree(freePrintDetails).at("/printingMinimumSheets/COLOR").intValue());
        var unavailable = json.valueToTree(new Price(PriceStatus.UNAVAILABLE, null, List.of(missing)));
        assertTrue(unavailable.get("details").isNull());
        assertEquals("chroma.COLOR", unavailable.at("/diagnostics/0/field").textValue());
    }

    @ParameterizedTest
    @ValueSource(longs = {27, 30, 9_007_199_254_740_991L, 9_007_199_254_740_992L, 10_000_000_200_000_001L})
    void alwaysSerializesCapacityAsExactDecimalString(long capacity) throws Exception {
        var layout = new Layout(CoordinateSystem.PHYSICAL_SHEET, "0", "0", "1", "1", 1, 1,
                Long.toString(capacity), 1, CalculationRequestDto.Orientation.AS_GIVEN,
                CalculationRequestDto.Orientation.AS_GIVEN);
        var wire = json.readTree(json.writeValueAsString(layout));
        assertEquals(Long.toString(capacity), wire.get("capacity").textValue());
        for (String field : List.of("rows", "columns", "requiredSheets")) {
            assertTrue(wire.get(field).isInt(), field);
        }
    }

    @Test
    void preservesCapacityCalculatedByCoreForTheLargeGrid() throws Exception {
        var sheetSide = new BigDecimal("107.500001");
        var productSide = new BigDecimal("0.000001");
        var zero = BigDecimal.ZERO;
        var edges = new LayoutInput.EdgesMm(zero, zero, zero, zero);
        var asGiven = Set.of(LayoutInput.Orientation.AS_GIVEN);
        var input = new LayoutInput(new LayoutInput.SheetSize(sheetSide, sheetSide),
                new LayoutInput.ProductSize(productSide, productSide),
                new LayoutInput.Settings(edges, edges, edges, zero, asGiven, asGiven));
        var result = assertInstanceOf(Cutting.Success.class, new LayoutEngine(CompatibilityProfile.CALCULATOR_1_0)
                .calculate(new Cutting.Request(input, OptionalInt.of(1))));
        var grid = result.layout();
        assertEquals(100_000_001, grid.columns());
        assertEquals(100_000_001, grid.rows());
        assertEquals(10_000_000_200_000_001L, grid.capacity());

        var wireLayout = new Layout(CoordinateSystem.PHYSICAL_SHEET, grid.firstProductXMm().toPlainString(),
                grid.firstProductYMm().toPlainString(), grid.columnStepMm().toPlainString(),
                grid.rowStepMm().toPlainString(), grid.columns(), grid.rows(), Long.toString(grid.capacity()),
                result.requiredSheets().orElseThrow(), CalculationRequestDto.Orientation.AS_GIVEN,
                CalculationRequestDto.Orientation.AS_GIVEN);
        var wire = json.readTree(json.writeValueAsString(wireLayout));
        assertEquals("10000000200000001", wire.get("capacity").textValue());
        assertEquals(100_000_001, wire.get("columns").intValue());
        assertEquals(100_000_001, wire.get("rows").intValue());
        assertEquals(1, wire.get("requiredSheets").intValue());
    }

    @ParameterizedTest
    @CsvSource({"INVALID_JSON,400", "JSON_LIMIT_EXCEEDED,400", "INVALID_REQUEST,400", "ACCESS_DENIED,403",
            "CSRF_DENIED,403", "PAYLOAD_TOO_LARGE,413", "UNSUPPORTED_MEDIA_TYPE,415", "UNSUPPORTED_CONTENT_ENCODING,415",
            "INVALID_COMMAND,422", "RATE_LIMITED,429", "CONTEXT_UNAVAILABLE,503", "INTERNAL_ERROR,500"})
    void serializesStableProblemCodeAndHttpStatus(ApiProblemDto.Code code, int status) throws Exception {
        var dto = new ApiProblemDto(code, List.of());
        var wire = json.readTree(json.writeValueAsString(dto));
        assertEquals(code.name(), wire.get("code").textValue());
        assertEquals(status, wire.get("status").intValue());
        assertEquals(3, wire.size());
    }

    @ParameterizedTest
    @CsvSource({"INVALID_INPUT,INVALID_COMMAND", "ACCESS_DENIED,ACCESS_DENIED",
            "TECHNOLOGY_UNAVAILABLE,CONTEXT_UNAVAILABLE", "ACTIVE_TRANSACTION,INTERNAL_ERROR"})
    void mapsApplicationRejectionWithoutProjectingCore(CalculateOrderResult.Reason reason, ApiProblemDto.Code code) {
        assertEquals(code, ApiProblemDto.Code.forRejection(reason));
    }
}
