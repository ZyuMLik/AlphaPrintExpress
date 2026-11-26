package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.model.Calculator.Calculator;
import com.zyumlik.springboot.alphaprintexpress.model.PaperPrices;
import com.zyumlik.springboot.alphaprintexpress.model.PostPrintingProcessing;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfPrinting;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CalculatorPricingTest {

    private static final String MATERIAL = "Synthetic matte";
    private static final String SHEET_FORMAT = "324x487";
    private static final List<PriceOfPrinting> ZERO_PRINTING = List.of(new PriceOfPrinting(), new PriceOfPrinting());
    private static final List<PriceOfPrinting> PRINTING = List.of(printing("4+0", 110), printing("1+0", 20));
    private static final List<PaperPrices> ZERO_PAPER = List.of(paper(MATERIAL, 150, SHEET_FORMAT, 0, 0));

    // Calculator.price looks up these four entries even when all operation counts are zero.
    private static final List<PostPrintingProcessing> ZERO_FINISHING = Stream
            .of("Биговка", "Фальцовка", "Перфорация", "Сверление")
            .map(name -> {
                var row = new PostPrintingProcessing();
                row.setName(name);
                row.setPrice(0);
                return row;
            })
            .toList();

    @Nested
    class PaperCost {

        @Test
        void onlyExactMaterialNameMatches() {
            var calculator = calculator(1);
            var prices = List.of(
                    paper("Synthetic matte plus", 150, SHEET_FORMAT, 99, 0),
                    paper("synthetic matte", 150, SHEET_FORMAT, 88, 0),
                    paper(MATERIAL, 150, SHEET_FORMAT, 21, 0));

            assertEquals(21.0, price(calculator, ZERO_PRINTING, prices));
        }

        @ParameterizedTest(name = "requested {0} g/m² uses {1} g/m²")
        @CsvSource({"130, 130, 13", "140, 130, 13", "160, 170, 17"})
        void selectsExactOrClosestDensity(int requested, int expectedDensity, int expectedCost) {
            var calculator = calculator(1);
            calculator.setDensity(requested);
            var prices = List.of(paper(MATERIAL, 130, SHEET_FORMAT, 13, 0),
                    paper(MATERIAL, 170, SHEET_FORMAT, 17, 0));

            assertEquals((double) expectedCost, price(calculator, ZERO_PRINTING, prices));
            assertEquals(expectedDensity, calculator.getDensity());
        }

        @ParameterizedTest(name = "rows reversed {0}, tie at 150 g/m² uses {1} g/m²")
        @CsvSource({"false, 170, 17", "true, 130, 13"})
        void densityTieUsesLastDensityInInputOrder(boolean reversed, int expectedDensity, int expectedCost) {
            var calculator = calculator(1);
            var lighter = paper(MATERIAL, 130, SHEET_FORMAT, 13, 0);
            var heavier = paper(MATERIAL, 170, SHEET_FORMAT, 17, 0);
            var prices = reversed ? List.of(heavier, lighter) : List.of(lighter, heavier);

            assertEquals((double) expectedCost, price(calculator, ZERO_PRINTING, prices));
            assertEquals(expectedDensity, calculator.getDensity());
        }

        @ParameterizedTest(name = "sheet {0}×{1}, SRA3 row first {2}, cost {3}")
        @CsvSource({"324, 487, true, 12", "324, 487, false, 30",
                "320, 450, true, 12", "320, 450, false, 30"})
        void firstMatchingRowWinsRegardlessOfFormat(int sheetWidth, int sheetHeight,
                                                     boolean sraFirst, int expectedCost) {
            var calculator = calculator(1);
            calculator.setWidthPaper(sheetWidth);
            calculator.setHeightPaper(sheetHeight);
            var sra = paper(MATERIAL, 150, "320x450", 12, 0);
            var other = paper(MATERIAL, 150, SHEET_FORMAT, 30, 0);
            var prices = sraFirst ? List.of(sra, other) : List.of(other, sra);

            assertEquals((double) expectedCost, price(calculator, ZERO_PRINTING, prices));
        }

        @ParameterizedTest(name = "paper price type {0} yields {1}")
        @CsvSource({"general, 19", "agency, 7", "unknown, 19"})
        void agencyAloneUsesAgencyPaperPrice(String priceType, int expectedCost) {
            var calculator = calculator(1);
            calculator.setPriceType(priceType);
            var prices = List.of(paper(MATERIAL, 150, SHEET_FORMAT, 19, 7));

            assertEquals((double) expectedCost, price(calculator, ZERO_PRINTING, prices));
        }

        @ParameterizedTest(name = "empty paper list {0}")
        @ValueSource(booleans = {false, true})
        void throwsForMissingMaterialOrEmptyPaperList(boolean empty) {
            var calculator = calculator(1);
            List<PaperPrices> prices = empty ? List.of()
                    : List.of(paper("Other material", 150, SHEET_FORMAT, 12, 0));

            assertThrows(IndexOutOfBoundsException.class, () -> price(calculator, ZERO_PRINTING, prices));
        }

        // Same five products, one or two per sheet, at 11 per sheet.
        @ParameterizedTest(name = "product height {0} mm needs {1} sheets, paper cost {2}")
        @CsvSource({"250, 5, 55", "200, 3, 33"})
        void chargesForPrintedSheets(int productHeight, int expectedSheets, int expectedCost) {
            var calculator = calculator(5);
            calculator.setHeightProduct(productHeight);
            var prices = List.of(paper(MATERIAL, 150, SHEET_FORMAT, 11, 0));

            assertAll(
                    () -> assertEquals(expectedSheets, calculator.quantityOfSheets()),
                    () -> assertEquals((double) expectedCost, price(calculator, ZERO_PRINTING, prices))
            );
        }
    }

    @Nested
    class PrintingCost {

        // Two sheets: 110 per color side and 20 per mono side before the first threshold.
        @ParameterizedTest(name = "{0} on two sheets costs {1}")
        @CsvSource({"4+0, 220", "4+4, 440", "4+1, 260", "1+0, 40", "1+1, 80"})
        void chargesForColorAndMonoSides(String chroma, int expectedCost) {
            var calculator = calculator(2);
            calculator.setChroma(chroma);

            assertEquals((double) expectedCost, price(calculator, PRINTING, ZERO_PAPER));
        }

        // One product per sheet. The last two columns are the expected rates for color and mono.
        @ParameterizedTest(name = "{0} sheets: color {1}, mono {2} per sheet")
        @CsvSource(textBlock = """
                 4, 110, 20
                 5, 109, 19
                 6, 109, 19
                 9, 109, 19
                10, 108, 18
                11, 108, 18
                19, 108, 18
                20, 107, 17
                21, 107, 17
                29, 107, 17
                30, 106, 16
                31, 106, 16
                49, 106, 16
                50, 105, 15
                51, 105, 15
                99, 105, 15
               100, 104, 14
               101, 104, 14
               199, 104, 14
               200, 103, 13
               201, 103, 13
               299, 103, 13
               300, 102, 12
               301, 102, 12
               499, 102, 12
               500, 101, 11
               501, 101, 11
               999, 101, 11
              1000, 100, 10
              1001, 100, 10
                """)
        void selectsBothRatesAtEachTierBoundary(int sheets, int colorRate, int monoRate) {
            var color = calculator(sheets);
            var mono = calculator(sheets);
            mono.setChroma("1+0");

            assertAll(
                    () -> assertEquals(sheets, color.quantityOfSheets()),
                    () -> assertEquals((double) sheets * colorRate, price(color, PRINTING, ZERO_PAPER)),
                    () -> assertEquals((double) sheets * monoRate, price(mono, PRINTING, ZERO_PAPER))
            );
        }

        @ParameterizedTest(name = "agency, {0} sheets")
        @ValueSource(ints = {1, 49, 1000, 1001})
        void agencyUsesTheHighestVolumeColumnForBothSides(int sheets) {
            var calculator = calculator(sheets);
            calculator.setPriceType("agency");
            calculator.setChroma("4+1");

            assertEquals(sheets * 110.0, price(calculator, PRINTING, ZERO_PAPER)); // 100 color + 10 mono
        }

        @ParameterizedTest(name = "{0}: original {1}, swapped {2}")
        @CsvSource({"4+0, 110, 20", "1+0, 20, 110", "4+1, 130, 130"})
        void swappingRowsOverridesTheirChromaLabels(String chroma, int originalCost, int swappedCost) {
            var calculator = calculator(1);
            calculator.setChroma(chroma);
            var swapped = List.of(PRINTING.get(1), PRINTING.get(0));

            assertEquals((double) originalCost, price(calculator, PRINTING, ZERO_PAPER));
            assertEquals((double) swappedCost, price(calculator, swapped, ZERO_PAPER));
        }

        @ParameterizedTest(name = "{0} requested and only its tariff row exists")
        @CsvSource({"4+0, 110", "1+0, 20"})
        void throwsEvenWhenTheOnlyNeededTariffRowIsPresent(String chroma, int rate) {
            var calculator = calculator(1);
            calculator.setChroma(chroma);

            assertThrows(IndexOutOfBoundsException.class,
                    () -> price(calculator, List.of(printing(chroma, rate)), ZERO_PAPER));
        }

        @Test
        void unknownChromaChargesZeroForPrinting() {
            var calculator = calculator(1);
            calculator.setChroma("unknown");

            assertEquals(0.0, price(calculator, PRINTING, ZERO_PAPER));
        }

        @Test
        void unknownPriceTypeUsesTheStandardPrintingTier() {
            var calculator = calculator(5);
            calculator.setPriceType("unknown");

            assertEquals(545.0, price(calculator, PRINTING, ZERO_PAPER)); // 5 × 109
        }

        // Same eight products. A 250×200 mm product fits twice lengthwise and changes the tier.
        @ParameterizedTest(name = "product height {0} mm needs {1} sheets, printing cost {2}")
        @CsvSource({"250, 8, 872", "200, 4, 440"})
        void capacityChangesBothNumberOfSheetsAndPrintingTier(int productHeight, int expectedSheets,
                                                             int expectedCost) {
            var calculator = calculator(8);
            calculator.setHeightProduct(productHeight);

            assertAll(
                    () -> assertEquals(expectedSheets, calculator.quantityOfSheets()),
                    () -> assertEquals((double) expectedCost, price(calculator, PRINTING, ZERO_PAPER))
            );
        }
    }

    // Two one-up sheets: base paper cost 2 × 17 and base printing cost 2 × 110.
    @ParameterizedTest(name = "{0}×{1} mm, factor {2}: paper {3}, printing {4}")
    @CsvSource({"324, 487, 2, 34, 220", "487, 324, 2, 34, 220",
            "324, 488, 2, 68, 440", "488, 324, 2, 68, 440",
            "488, 488, 2, 68, 440", "324, 488, 1.5, 51, 330"})
    void appliesLongSheetFactorOnceToEachCost(int width, int height, double factor,
                                              int expectedPaperCost, int expectedPrintingCost) {
        var calculator = calculator(2);
        calculator.setWidthPaper(width);
        calculator.setHeightPaper(height);
        calculator.setMultiplicationFactorForLongSheets(factor);
        var paperPrices = List.of(paper(MATERIAL, 150, SHEET_FORMAT, 17, 0));

        assertAll(
                () -> assertEquals(2, calculator.quantityOfSheets()),
                () -> assertEquals((double) expectedPaperCost, price(calculator, ZERO_PRINTING, paperPrices)),
                () -> assertEquals((double) expectedPrintingCost, price(calculator, PRINTING, ZERO_PAPER))
        );
    }

    private static Calculator calculator(int quantity) {
        var calculator = new Calculator();
        calculator.setWidthPaper(324);
        calculator.setHeightPaper(487);
        calculator.setWidthProduct(250);
        calculator.setHeightProduct(250);
        calculator.setCutMarksDistance(0);
        calculator.setQuantityOfProduct(quantity);
        calculator.setNamePaper(MATERIAL);
        calculator.setDensity(150);
        calculator.setChroma("4+0");
        calculator.setPriceType("general");
        calculator.setMultiplicationFactorForLongSheets(2);
        calculator.setNameLamination("Без ламинации");
        calculator.setPostPrintingProcessing(List.of());
        return calculator;
    }

    private static double price(Calculator calculator, List<PriceOfPrinting> printing, List<PaperPrices> paper) {
        return calculator.price(printing, paper, List.of(), ZERO_FINISHING);
    }

    private static PaperPrices paper(String name, int density, String format, int standardRate, int agencyRate) {
        var row = new PaperPrices();
        row.setName(name);
        row.setDensity(density);
        row.setFormat(format);
        row.setPrice(standardRate);
        row.setPriceAgency(agencyRate);
        return row;
    }

    private static PriceOfPrinting printing(String chroma, int firstRate) {
        var row = new PriceOfPrinting();
        row.setChroma(chroma);
        row.setCirculationUpTo1(firstRate);
        row.setCirculationUpTo5(firstRate - 1);
        row.setCirculationUpTo10(firstRate - 2);
        row.setCirculationUpTo20(firstRate - 3);
        row.setCirculationUpTo30(firstRate - 4);
        row.setCirculationUpTo50(firstRate - 5);
        row.setCirculationUpTo100(firstRate - 6);
        row.setCirculationUpTo200(firstRate - 7);
        row.setCirculationUpTo300(firstRate - 8);
        row.setCirculationUpTo500(firstRate - 9);
        row.setCirculationUpTo1000(firstRate - 10);
        return row;
    }
}
