package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.controller.CalculatorController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.CalculatorRestController;
import com.zyumlik.springboot.alphaprintexpress.model.Calculator.Calculator;
import com.zyumlik.springboot.alphaprintexpress.model.PaperPrices;
import com.zyumlik.springboot.alphaprintexpress.model.PostPrintingProcessing;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLamination;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLaminationAgency;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfPrinting;
import com.zyumlik.springboot.alphaprintexpress.service.PricesService.PricesService;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.ui.ExtendedModelMap;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CalculatorLaminationAndFinishingTest {

    private static final String NO_LAMINATION = "Без ламинации";
    private static final String FILM = "Synthetic matte film";
    private static final String PAPER = "Synthetic paper";
    private static final String CUT = "Резка";
    private static final String CORNERS = "Скругление углов";
    private static final String BADGE_HOLE = "Вырубка отверстия на бейдж";
    private static final String BEND = "Биговка";
    private static final String FOLD = "Фальцовка";
    private static final String PERFORATE = "Перфорация";
    private static final String DRILL = "Сверление";

    private static final List<PriceOfPrinting> ZERO_PRINTING = List.of(new PriceOfPrinting(), new PriceOfPrinting());
    private static final List<PaperPrices> ZERO_PAPER = List.of(zeroPaper());
    private static final List<PostPrintingProcessing> FINISHING_RATES = List.of(
            finishing(CUT, 2.5), finishing(CORNERS, 3.5), finishing(BADGE_HOLE, 5),
            finishing(BEND, 7), finishing(FOLD, 11), finishing(PERFORATE, 13), finishing(DRILL, 17));
    private static final List<PriceOfLamination> TIERED_FILM = List.of(tieredFilm());

    @Nested
    class Lamination {

        @ParameterizedTest(name = "lamination disabled, empty price list: {0}")
        @ValueSource(booleans = {false, true})
        void costsZeroWithLaminationDisabled(boolean empty) {
            var calculator = calculator(2);
            calculator.setMicrons(42);

            assertEquals(0.0, laminationCost(calculator, empty ? List.of() : TIERED_FILM));
            assertEquals(42, calculator.getMicrons());
        }

        @Test
        void matchesFilmNameExactly() {
            var prices = List.of(film("Synthetic matte film plus", 32, 91),
                    film("synthetic matte film", 32, 89), film(FILM, 32, 23));

            assertEquals(23.0, laminationCost(laminated(1), prices));
        }

        @ParameterizedTest(name = "{0} µm selects {1} µm")
        @CsvSource({"32, 32, 19", "40, 32, 19", "46, 52, 13"})
        void selectsExactOrNearestThickness(int requestedMicrons, int expectedMicrons, int expectedCost) {
            var calculator = laminated(1);
            calculator.setMicrons(requestedMicrons);
            var prices = List.of(film(FILM, 32, 19), film(FILM, 52, 13));

            assertEquals((double) expectedCost, laminationCost(calculator, prices));
            assertEquals(expectedMicrons, calculator.getMicrons());
        }

        @ParameterizedTest(name = "rows reversed: {0}, tie selects {1} µm")
        @CsvSource({"false, 52, 13", "true, 32, 19"})
        void thicknessTieFollowsLastCandidate(boolean reversed, int expectedMicrons, int expectedCost) {
            var calculator = laminated(1);
            calculator.setMicrons(42);
            var thin = film(FILM, 32, 19);
            var thick = film(FILM, 52, 13);
            var prices = reversed ? List.of(thick, thin) : List.of(thin, thick);

            assertEquals((double) expectedCost, laminationCost(calculator, prices));
            assertEquals(expectedMicrons, calculator.getMicrons());
        }

        @ParameterizedTest(name = "rows reversed: {0}, duplicate thickness costs {1}")
        @CsvSource({"false, 19", "true, 7"})
        void duplicateNameAndThicknessUseFirstMatchingRow(boolean reversed, int expectedCost) {
            var first = film(FILM, 32, 19);
            var second = film(FILM, 32, 7);
            var prices = reversed ? List.of(second, first) : List.of(first, second);

            assertEquals((double) expectedCost, laminationCost(laminated(1), prices));
        }

        // Ten one-up sheets select the second tier in either price list.
        @ParameterizedTest(name = "HTML and JSON lamination for price type {0}")
        @CsvSource(delimiter = '|', value = {"general | 140,00", "agency | 80,00", "unknown | 80,00"})
        void controllersSelectLaminationPriceList(String priceType, String expectedTotal) {
            var standard = film(FILM, 32, 18);
            standard.setCirculationUpTo10(14);
            var agency = new PriceOfLaminationAgency();
            agency.setName(FILM);
            agency.setMicrons(32);
            agency.setCirculationUpTo1(10);
            agency.setCirculationUpTo10(8);

            var htmlController = new CalculatorController();
            var jsonController = new CalculatorRestController();
            configurePrices(htmlController, standard, agency);
            configurePrices(jsonController, standard, agency);

            var htmlRequest = laminated(10);
            htmlRequest.setPriceType(priceType);
            var jsonRequest = laminated(10);
            jsonRequest.setPriceType(priceType);

            var model = new ExtendedModelMap();
            htmlController.calculatorPricesResult(htmlRequest, model);
            var response = jsonController.calculatorPricesResult(jsonRequest);

            assertAll(
                    () -> assertEquals(expectedTotal, model.get("price"), "HTML price"),
                    () -> assertEquals(expectedTotal, response.get("price"), "JSON price")
            );
        }

        @ParameterizedTest(name = "lamination enabled, empty price list: {0}")
        @ValueSource(booleans = {false, true})
        void throwsWhenSelectedFilmIsMissing(boolean empty) {
            var prices = empty ? List.<PriceOfLamination>of() : List.of(film("Other film", 32, 19));

            assertThrows(IndexOutOfBoundsException.class, () -> laminationCost(laminated(2), prices));
        }

        // At one product per sheet, the run size is the sheet count.
        @ParameterizedTest(name = "{0} sheets at {1} per sheet")
        @CsvSource(textBlock = """
                  9, 37
                 10, 31
                 11, 31
                 24, 31
                 25, 26
                 26, 26
                 49, 26
                 50, 22
                 51, 22
                 99, 22
                100, 19
                101, 19
                249, 19
                250, 16
                251, 16
                499, 16
                500, 13
                501, 13
                """)
        void selectsRateBeforeAtAndAfterEachThreshold(int sheets, int expectedRate) {
            var calculator = laminated(sheets);

            assertEquals(sheets, calculator.quantityOfSheets());
            assertEquals((double) sheets * expectedRate, laminationCost(calculator, TIERED_FILM));
        }

        // The same 12 products require 12 one-up sheets or 6 two-up sheets.
        @ParameterizedTest(name = "product height {0} mm needs {1} sheets, costs {2}")
        @CsvSource({"250, 12, 372", "200, 6, 222"})
        void changingCapacityChangesSheetCountAndLaminationTier(int productHeight, int expectedSheets,
                                                                 int expectedCost) {
            var calculator = laminated(12);
            calculator.setHeightProduct(productHeight);

            assertEquals(expectedSheets, calculator.quantityOfSheets());
            assertEquals((double) expectedCost, laminationCost(calculator, TIERED_FILM));
        }

        @ParameterizedTest(name = "two sheets, print mode {0}")
        @ValueSource(strings = {"4+0", "4+4", "4+1", "1+0", "1+1"})
        void laminatesAtTheSameRateForEveryPrintMode(String chroma) {
            var calculator = laminated(2);
            calculator.setChroma(chroma);

            assertEquals(14.0, laminationCost(calculator, List.of(film(FILM, 32, 7))));
        }

        @ParameterizedTest(name = "{0}×{1} mm, factor {2}, lamination costs {3}")
        @CsvSource({"324, 487, 2, 16", "487, 324, 2, 16", "324, 488, 2, 32",
                "488, 324, 2, 32", "488, 488, 2, 32", "324, 488, 1.5, 24"})
        void appliesLongSheetFactorOnce(int width, int height, double factor, int expectedCost) {
            var calculator = laminated(2);
            calculator.setWidthPaper(width);
            calculator.setHeightPaper(height);
            calculator.setMultiplicationFactorForLongSheets(factor);

            assertEquals(2, calculator.quantityOfSheets());
            assertEquals((double) expectedCost, laminationCost(calculator, List.of(film(FILM, 32, 8))));
        }

        @ParameterizedTest(name = "{0}×{1} mm keeps the same thickness selection")
        @CsvSource({"324, 487", "320, 450"})
        void thicknessSelectionDoesNotDependOnSheetFormat(int width, int height) {
            var calculator = laminated(2);
            calculator.setWidthPaper(width);
            calculator.setHeightPaper(height);
            calculator.setMicrons(46);
            var prices = List.of(film(FILM, 32, 19), film(FILM, 52, 13));

            assertEquals(26.0, laminationCost(calculator, prices));
            assertEquals(52, calculator.getMicrons());
        }
    }

    @Nested
    class Finishing {

        @ParameterizedTest(name = "disabled checkbox rates absent: {0}")
        @ValueSource(booleans = {false, true})
        void costsZeroWhenAllOperationsAreDisabled(boolean omitCheckboxRates) {
            var prices = omitCheckboxRates ? withoutFinishingRates(CUT, CORNERS, BADGE_HOLE) : FINISHING_RATES;

            assertEquals(0.0, finishingCost(calculator(2), prices));
        }

        @ParameterizedTest(name = "{0} on two products costs {1}")
        @CsvSource(delimiter = '|', value = {CUT + " | 5", CORNERS + " | 7", BADGE_HOLE + " | 10"})
        void selectedCheckboxChargesOncePerProduct(String operation, double expectedCost) {
            var calculator = calculator(2);
            calculator.setPostPrintingProcessing(List.of(operation));

            assertEquals(expectedCost, finishingCost(calculator, FINISHING_RATES));
        }

        @ParameterizedTest(name = "{0}, {1} per product on two products costs {2}")
        @CsvSource({
                BEND + ", 0, 0", BEND + ", 1, 14", BEND + ", 3, 42", BEND + ", -2, -28",
                FOLD + ", 0, 0", FOLD + ", 1, 22", FOLD + ", 3, 66", FOLD + ", -2, -44",
                PERFORATE + ", 0, 0", PERFORATE + ", 1, 26", PERFORATE + ", 3, 78", PERFORATE + ", -2, -52",
                DRILL + ", 0, 0", DRILL + ", 1, 34", DRILL + ", 3, 102", DRILL + ", -2, -68"
        })
        void multipliesRateByCountAndRunIncludingNegativeCounts(String operation, int count, double expectedCost) {
            var calculator = calculator(2);
            switch (operation) {
                case BEND -> calculator.setBendingQuantity(count);
                case FOLD -> calculator.setFoldingQuantity(count);
                case PERFORATE -> calculator.setPerforationQuantity(count);
                case DRILL -> calculator.setDrillingQuantity(count);
                default -> throw new IllegalArgumentException(operation);
            }

            assertEquals(expectedCost, finishingCost(calculator, FINISHING_RATES));
        }

        @Test
        void addsAllSelectedOperations() {
            var calculator = calculator(2);
            calculator.setPostPrintingProcessing(List.of(CUT, CORNERS, BADGE_HOLE));
            calculator.setBendingQuantity(2);
            calculator.setFoldingQuantity(1);
            calculator.setPerforationQuantity(3);
            calculator.setDrillingQuantity(1);

            // Per product: 2.5 + 3.5 + 5 + 14 + 11 + 39 + 17 = 92.
            assertEquals(184.0, finishingCost(calculator, FINISHING_RATES));
        }

        @ParameterizedTest(name = "cutting {0} products costs {1}")
        @CsvSource({"0, 0", "1, 2.5", "5, 12.5"})
        void finishingScalesWithRunSize(int run, double expectedCost) {
            assertEquals(expectedCost, finishingCost(withCutting(run), FINISHING_RATES));
        }

        @ParameterizedTest(name = "same run on {1} sheets")
        @CsvSource({"250, 5", "200, 3"})
        void finishingDoesNotScaleWithSheetsAtFixedRun(int productHeight, int expectedSheets) {
            var calculator = withCutting(5);
            calculator.setHeightProduct(productHeight);

            assertEquals(expectedSheets, calculator.quantityOfSheets());
            assertEquals(12.5, finishingCost(calculator, FINISHING_RATES));
        }

        @ParameterizedTest(name = "missing selected rate for {0}")
        @ValueSource(strings = {CUT, CORNERS, BADGE_HOLE})
        void throwsWhenSelectedCheckboxRateIsMissing(String operation) {
            var calculator = calculator(2);
            calculator.setPostPrintingProcessing(List.of(operation));

            assertThrows(IndexOutOfBoundsException.class,
                    () -> finishingCost(calculator, withoutFinishingRates(operation)));
        }

        @Test
        void throwsWhenEnabledCountedRateIsMissing() {
            var calculator = calculator(2);
            calculator.setBendingQuantity(1);

            assertThrows(IndexOutOfBoundsException.class,
                    () -> finishingCost(calculator, withoutFinishingRates(BEND)));
        }

        @ParameterizedTest(name = "missing rate for zero-count operation {0}")
        @ValueSource(strings = {BEND, FOLD, PERFORATE, DRILL})
        void throwsWhenDisabledCountedRateIsMissing(String operation) {
            assertThrows(IndexOutOfBoundsException.class,
                    () -> finishingCost(calculator(2), withoutFinishingRates(operation)));
        }

        @Test
        void throwsOnEmptyRatesEvenWithAllOperationsDisabled() {
            assertThrows(IndexOutOfBoundsException.class, () -> finishingCost(calculator(2), List.of()));
        }

        @ParameterizedTest(name = "duplicate rates first: {0}, cutting {1}, bending {2}")
        @CsvSource({"false, 5, 14", "true, 18, 62"})
        void duplicateRatesUseTheFirstMatchingRow(boolean duplicatesFirst, double cutCost, double bendCost) {
            var duplicates = List.of(finishing(CUT, 9), finishing(BEND, 31));
            var prices = (duplicatesFirst
                    ? Stream.concat(duplicates.stream(), FINISHING_RATES.stream())
                    : Stream.concat(FINISHING_RATES.stream(), duplicates.stream())).toList();
            var bending = calculator(2);
            bending.setBendingQuantity(1);

            assertAll(
                    () -> assertEquals(cutCost, finishingCost(withCutting(2), prices)),
                    () -> assertEquals(bendCost, finishingCost(bending, prices))
            );
        }

        @ParameterizedTest(name = "{0}×{1} mm, factor {2}, same finishing cost")
        @CsvSource({"324, 487, 2", "324, 488, 2", "488, 324, 1.5"})
        void longSheetFactorDoesNotMultiplyFinishing(int width, int height, double factor) {
            var calculator = withCutting(2);
            calculator.setBendingQuantity(1);
            calculator.setWidthPaper(width);
            calculator.setHeightPaper(height);
            calculator.setMultiplicationFactorForLongSheets(factor);

            assertEquals(19.0, finishingCost(calculator, FINISHING_RATES)); // 2 × (2.5 + 7)
        }

        @Test
        void chargesFinishingWhenNoProductFits() {
            var calculator = withCutting(5);
            calculator.setWidthProduct(500);
            calculator.setHeightProduct(500);
            calculator.setDrillingQuantity(1);

            assertAll(
                    () -> assertEquals(0, calculator.cutting()),
                    () -> assertEquals(0, calculator.quantityOfSheets()),
                    () -> assertEquals(97.5, finishingCost(calculator, FINISHING_RATES)) // 5 × (2.5 + 17)
            );
        }

        @ParameterizedTest(name = "price type {0}, same finishing cost")
        @ValueSource(strings = {"general", "agency", "unknown"})
        void finishingRatesDoNotDependOnPriceType(String priceType) {
            var calculator = withCutting(2);
            calculator.setPriceType(priceType);
            calculator.setBendingQuantity(1);

            assertEquals(19.0, finishingCost(calculator, FINISHING_RATES));
        }
    }

    private static Calculator calculator(int run) {
        var calculator = new Calculator();
        calculator.setWidthPaper(324);
        calculator.setHeightPaper(487);
        calculator.setWidthProduct(250);
        calculator.setHeightProduct(250);
        calculator.setCutMarksDistance(0);
        calculator.setQuantityOfProduct(run);
        calculator.setMultiplicationFactorForLongSheets(2);
        calculator.setChroma("4+0");
        calculator.setPriceType("general");
        calculator.setNamePaper(PAPER);
        calculator.setDensity(150);
        calculator.setNameLamination(NO_LAMINATION);
        calculator.setPostPrintingProcessing(List.of());
        return calculator;
    }

    private static Calculator laminated(int run) {
        var calculator = calculator(run);
        calculator.setNameLamination(FILM);
        calculator.setMicrons(32);
        return calculator;
    }

    private static Calculator withCutting(int run) {
        var calculator = calculator(run);
        calculator.setPostPrintingProcessing(List.of(CUT));
        return calculator;
    }

    private static double laminationCost(Calculator calculator, List<PriceOfLamination> prices) {
        // Zero operation counts make the finishing contribution zero even with a populated price list.
        return calculator.price(ZERO_PRINTING, ZERO_PAPER, prices, FINISHING_RATES);
    }

    private static double finishingCost(Calculator calculator, List<PostPrintingProcessing> prices) {
        return calculator.price(ZERO_PRINTING, ZERO_PAPER, List.of(), prices);
    }

    private static List<PostPrintingProcessing> withoutFinishingRates(String... names) {
        var omitted = List.of(names);
        return FINISHING_RATES.stream().filter(row -> !omitted.contains(row.getName())).toList();
    }

    private static PaperPrices zeroPaper() {
        var row = new PaperPrices();
        row.setName(PAPER);
        row.setDensity(150);
        return row;
    }

    private static PriceOfLamination film(String name, int microns, int firstRate) {
        var row = new PriceOfLamination();
        row.setName(name);
        row.setMicrons(microns);
        row.setCirculationUpTo1(firstRate);
        return row;
    }

    private static PriceOfLamination tieredFilm() {
        var row = film(FILM, 32, 37);
        row.setCirculationUpTo10(31);
        row.setCirculationUpTo25(26);
        row.setCirculationUpTo50(22);
        row.setCirculationUpTo100(19);
        row.setCirculationUpTo250(16);
        row.setCirculationUpTo500(13);
        return row;
    }

    private static PostPrintingProcessing finishing(String name, double rate) {
        var row = new PostPrintingProcessing();
        row.setName(name);
        row.setPrice(rate);
        return row;
    }

    private static void configurePrices(Object controller, PriceOfLamination standard, PriceOfLaminationAgency agency) {
        ReflectionTestUtils.setField(controller, "printingPricesService", new FixturePrices<>(ZERO_PRINTING));
        ReflectionTestUtils.setField(controller, "paperPricesService", new FixturePrices<>(ZERO_PAPER));
        ReflectionTestUtils.setField(controller, "laminationPricesService", new FixturePrices<>(List.of(standard)));
        ReflectionTestUtils.setField(controller, "laminationAgencyPricesService", new FixturePrices<>(List.of(agency)));
        ReflectionTestUtils.setField(controller, "postPrintingProcessingPricesService", new FixturePrices<>(FINISHING_RATES));
    }

    private record FixturePrices<T>(List<T> rows) implements PricesService<T> {
        public List<T> getAllPrice() { return rows; }
        public void savePrice(T row) { throw new UnsupportedOperationException(); }
        public T getPrice(int id) { throw new UnsupportedOperationException(); }
        public void deletePrice(int id) { throw new UnsupportedOperationException(); }
    }
}
