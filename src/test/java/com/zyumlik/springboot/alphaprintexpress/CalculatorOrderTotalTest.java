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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.ui.ExtendedModelMap;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

@ResourceLock(Resources.LOCALE)
class CalculatorOrderTotalTest {

    private static final String PAPER = "Synthetic paper";
    private static final String FILM = "Synthetic film";
    private static final String NO_FILM = "Без ламинации";
    private static final String CUT = "Резка";
    private static final double EPSILON = 1e-9;

    private static final List<PaperPrices> FREE_PAPER = List.of(paper(150, 0, 0));
    private static final List<PriceOfPrinting> FREE_PRINTING = List.of(printing("4+0", 0, 0, 0),
            printing("1+0", 0, 0, 0));
    private static final Tariffs ORDER_TARIFFS = new Tariffs(
            List.of(printing("4+0", 11, 9, 4), printing("1+0", 5, 4, 2)),
            List.of(paper(150, 13, 8), paper(200, 31, 17)),
            List.of(film(32, 7), film(52, 15)),
            List.of(agencyFilm(32, 5), agencyFilm(52, 11)),
            finishing(0.13, 0.27));

    private Locale originalFormatLocale;

    @BeforeEach
    void useDeterministicJvmFormatLocale() {
        originalFormatLocale = Locale.getDefault(Locale.Category.FORMAT);
        Locale.setDefault(Locale.Category.FORMAT, Locale.US);
    }

    @AfterEach
    void restoreJvmFormatLocale() {
        Locale.setDefault(Locale.Category.FORMAT, originalFormatLocale);
    }

    static Stream<Arguments> completeOrders() {
        return Stream.of(
                // Card: 6×5 grid, 3 sheets; 3×13, 3×11, 3×7, 61×0.13.
                Arguments.of("business card",
                        new Order(50, 90, 324, 487, 2.5, 2, 61, "4+0", "general", true, 0),
                        new Breakdown(39, 33, 21, 7.93, 100.93),
                        new Quote(103.70, 1.70, 30, 3, 150, 32)),
                // A6: 2×4 grid, 8 sheets; 8×8, 8×(4+2), 8×5, 63×(0.13+0.27).
                Arguments.of("A6 agency",
                        new Order(105, 148, 324, 487, 3, 2, 63, "4+1", "agency", true, 1),
                        new Breakdown(64, 48, 40, 25.20, 177.20),
                        new Quote(176.40, 2.80, 8, 8, 150, 32)),
                // A5: 2×2 grid, 5 sheets; 5×1.5×(13, 18, 7), 17×(0.13+2×0.27).
                Arguments.of("A5 on long sheet",
                        new Order(148, 210, 324, 488, 3, 1.5, 17, "4+4", "general", true, 2),
                        new Breakdown(97.50, 135, 52.50, 11.39, 296.39),
                        new Quote(295.80, 17.40, 4, 5, 150, 32)),
                // Custom: 2×2 grid, 3 sheets; 3×8, 3×(2+2), 3×5, 10×2×0.27.
                Arguments.of("custom format",
                        new Order(123, 177, 320, 450, 2, 2, 10, "1+1", "agency", false, 2),
                        new Breakdown(24, 12, 15, 5.40, 56.40),
                        new Quote(56.00, 5.60, 4, 3, 150, 32))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("completeOrders")
    void calculatesComponentsRawTotalAndBothDisplayedQuotes(String name, Order order, Breakdown expected,
                                                             Quote displayed) {
        var tariffs = ORDER_TARIFFS;
        var films = order.priceType().equals("agency") ? tariffs.convertedAgencyFilm() : tariffs.standardFilm();
        var zeroFinishing = finishing(0, 0);

        assertAll(
                () -> assertEquals(expected.paper(),
                        withoutFilm(order).price(FREE_PRINTING, tariffs.paper(), List.of(), zeroFinishing),
                        EPSILON, "paper"),
                () -> assertEquals(expected.printing(),
                        withoutFilm(order).price(tariffs.printing(), FREE_PAPER, List.of(), zeroFinishing),
                        EPSILON, "printing"),
                () -> assertEquals(expected.lamination(),
                        order.calculator().price(FREE_PRINTING, FREE_PAPER, films, zeroFinishing),
                        EPSILON, "lamination"),
                () -> assertEquals(expected.finishing(),
                        withoutFilm(order).price(FREE_PRINTING, FREE_PAPER, List.of(), tariffs.finishing()),
                        EPSILON, "finishing"),
                () -> assertEquals(expected.rawTotal(), tariffs.rawPrice(order.calculator(), films),
                        EPSILON, "raw total"),
                () -> assertQuotes(displayed, calculateInBothHandlers(order::calculator, tariffs))
        );
    }

    // Only cutting has a nonzero synthetic tariff, so the unrounded price is isolated.
    @ParameterizedTest(name = "cutting {0} each, run {1}: unit {3}, displayed total {4}")
    @CsvSource(textBlock = """
            2,                   1,      2,                   2,   2
            1.24,                1,      1.24,                1.2, 1.2
            1.26,                1,      1.26,                1.3, 1.3
            0.14999999999999997, 1,      0.14999999999999997, 0.1, 0.1
            0.15,                1,      0.15,                0.2, 0.2
            0.15000000000000002, 1,      0.15000000000000002, 0.2, 0.2
            0.04,                1,      0.04,                0,   0
            0.05,                1,      0.05,                0.1, 0.1
            0.09,                1,      0.09,                0.1, 0.1
            0.35,                1,      0.35,                0.4, 0.4
            0.35,                3,      1.0499999999999998,  0.3, 0.9
            0.06,                100000, 6000,                0.1, 10000
            3,                   0,      0,                   0,   0
            """)
    void roundsUnitPriceThenRecomputesTotal(double cuttingRate, int run, double expectedRaw,
                                            double expectedUnit, double expectedTotal) {
        var tariffs = cuttingOnly(cuttingRate);
        Supplier<Calculator> request = () -> unlaminatedOneUpOrder(run);

        assertEquals(expectedRaw, tariffs.rawPrice(request.get(), List.of()));
        assertQuotes(new Quote(expectedTotal, expectedUnit, 1, run, 150, 40),
                calculateInBothHandlers(request, tariffs));
    }

    @ParameterizedTest(name = "JVM format locale {0}")
    @CsvSource(delimiter = '|', value = {"en-US | 1234.60", "ru-RU | 1234,60"})
    void htmlUnitUsesJvmLocaleAndJsonGroupsRussianAmounts(String languageTag, String htmlUnit) {
        Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag(languageTag));

        // 2×1234.56 = 2469.12 raw. Rounded unit 1234.60 gives 2469.20.
        var result = calculateInBothHandlers(() -> unlaminatedOneUpOrder(2), cuttingOnly(1234.56));
        assertAll(
                () -> assertEquals("2469,20", result.html().get("price")),
                () -> assertEquals(htmlUnit, result.html().get("pricePerProduct")),
                () -> assertEquals("2\u00a0469,20", result.json().get("price")),
                () -> assertEquals("1\u00a0234,60", result.json().get("pricePerProduct"))
        );
    }

    @Test
    void unknownPriceTypeCombinesStandardPaperAndPrintingWithAgencyFilm() {
        var order = new Order(250, 250, 324, 487, 0, 2, 3, "4+0", "unknown", true, 0);
        // 3×13 + 3×11 + 3×5 + 3×0.13 = 87.39; the rounded unit of 29.10 gives 87.30.
        var expected = new Quote(87.30, 29.10, 1, 3, 150, 32);
        assertEquals(87.39, ORDER_TARIFFS.rawPrice(order.calculator(), ORDER_TARIFFS.convertedAgencyFilm()), EPSILON);
        assertQuotes(expected, calculateInBothHandlers(order::calculator, ORDER_TARIFFS));
    }

    @ParameterizedTest(name = "impossible layout with cutting selected: {0}")
    @ValueSource(booleans = {false, true})
    void bothHandlersReturnAnAmountEvenWhenNothingFits(boolean cutting) {
        var order = new Order(500, 500, 324, 487, 0, 2, 3, "4+0", "general", cutting, 0);
        var expected = cutting ? new Quote(0.30, 0.10, 0, 0, 150, 32)
                : new Quote(0, 0, 0, 0, 150, 32);

        assertEquals(cutting ? 0.39 : 0,
                ORDER_TARIFFS.rawPrice(order.calculator(), ORDER_TARIFFS.standardFilm()), EPSILON);
        assertQuotes(expected, calculateInBothHandlers(order::calculator, ORDER_TARIFFS));
    }

    private static HandlerResults calculateInBothHandlers(Supplier<Calculator> request, Tariffs tariffs) {
        var mvc = new CalculatorController();
        var rest = new CalculatorRestController();
        tariffs.bindTo(mvc);
        tariffs.bindTo(rest);

        var model = new ExtendedModelMap();
        mvc.calculatorPricesResult(request.get(), model);
        return new HandlerResults(model, rest.calculatorPricesResult(request.get()));
    }

    private static void assertQuotes(Quote expected, HandlerResults result) {
        var html = result.html();
        var json = result.json();
        var calculator = (Calculator) html.get("calculator");
        assertAll(
                () -> assertEquals(expected, new Quote(
                        amount((String) html.get("price")), amount((String) html.get("pricePerProduct")),
                        (int) html.get("cuttingResult"), (int) html.get("quantityOfSheets"),
                        calculator.getDensity(), calculator.getMicrons()), "MVC numeric result"),
                () -> assertEquals(expected, new Quote(
                        amount(json.get("price")), amount(json.get("pricePerProduct")),
                        Integer.parseInt(json.get("cuttingResult")), Integer.parseInt(json.get("quantityOfSheets")),
                        Integer.parseInt(json.get("density")), Integer.parseInt(json.get("microns"))),
                        "REST numeric result")
        );
    }

    private static double amount(String value) {
        // Only US and Russian formats are used in these tests.
        return Double.parseDouble(value.replace("\u00a0", "").replace(',', '.'));
    }

    private static Tariffs cuttingOnly(double cuttingRate) {
        return new Tariffs(FREE_PRINTING, FREE_PAPER, List.of(), List.of(), finishing(cuttingRate, 0));
    }

    private static Calculator unlaminatedOneUpOrder(int run) {
        return withoutFilm(new Order(250, 250, 324, 487, 0, 2, run, "4+0", "general", true, 0));
    }

    private static Calculator withoutFilm(Order order) {
        var calculator = order.calculator();
        calculator.setNameLamination(NO_FILM);
        return calculator;
    }

    private static PriceOfPrinting printing(String chroma, int firstRate, int fiveSheetsRate, int agencyRate) {
        var row = new PriceOfPrinting();
        row.setChroma(chroma);
        row.setCirculationUpTo1(firstRate);
        row.setCirculationUpTo5(fiveSheetsRate);
        row.setCirculationUpTo1000(agencyRate);
        return row;
    }

    private static PaperPrices paper(int density, int standardRate, int agencyRate) {
        var row = new PaperPrices();
        row.setName(PAPER);
        row.setDensity(density);
        row.setPrice(standardRate);
        row.setPriceAgency(agencyRate);
        return row;
    }

    private static PriceOfLamination film(int microns, int rate) {
        var row = new PriceOfLamination();
        row.setName(FILM);
        row.setMicrons(microns);
        row.setCirculationUpTo1(rate);
        return row;
    }

    private static PriceOfLaminationAgency agencyFilm(int microns, int rate) {
        var row = new PriceOfLaminationAgency();
        row.setName(FILM);
        row.setMicrons(microns);
        row.setCirculationUpTo1(rate);
        return row;
    }

    private static List<PostPrintingProcessing> finishing(double cuttingRate, double bendingRate) {
        return List.of(operation(CUT, cuttingRate), operation("Биговка", bendingRate), operation("Фальцовка", 0),
                operation("Перфорация", 0), operation("Сверление", 0));
    }

    private static PostPrintingProcessing operation(String name, double rate) {
        var row = new PostPrintingProcessing();
        row.setName(name);
        row.setPrice(rate);
        return row;
    }

    private record Order(int width, int height, int sheetWidth, int sheetHeight, double marks, double longSheetFactor,
                         int run, String chroma, String priceType, boolean cutting, int bends) {
        Calculator calculator() {
            var calculator = new Calculator();
            calculator.setWidthProduct(width);
            calculator.setHeightProduct(height);
            calculator.setWidthPaper(sheetWidth);
            calculator.setHeightPaper(sheetHeight);
            calculator.setCutMarksDistance(marks);
            calculator.setMultiplicationFactorForLongSheets(longSheetFactor);
            calculator.setQuantityOfProduct(run);
            calculator.setChroma(chroma);
            calculator.setPriceType(priceType);
            calculator.setNamePaper(PAPER);
            calculator.setDensity(163);
            calculator.setNameLamination(FILM);
            calculator.setMicrons(40);
            calculator.setPostPrintingProcessing(cutting ? List.of(CUT) : List.of());
            calculator.setBendingQuantity(bends);
            return calculator;
        }
    }

    private record Tariffs(List<PriceOfPrinting> printing, List<PaperPrices> paper,
                           List<PriceOfLamination> standardFilm, List<PriceOfLaminationAgency> agencyFilm,
                           List<PostPrintingProcessing> finishing) {
        List<PriceOfLamination> convertedAgencyFilm() {
            return agencyFilm.stream().map(PriceOfLaminationAgency::priceOfLaminationAgencyConvertToPriceOfLamination)
                    .toList();
        }

        double rawPrice(Calculator calculator, List<PriceOfLamination> film) {
            return calculator.price(printing, paper, film, finishing);
        }

        void bindTo(Object controller) {
            ReflectionTestUtils.setField(controller, "printingPricesService", new FixturePrices<>(printing));
            ReflectionTestUtils.setField(controller, "paperPricesService", new FixturePrices<>(paper));
            ReflectionTestUtils.setField(controller, "laminationPricesService", new FixturePrices<>(standardFilm));
            ReflectionTestUtils.setField(controller, "laminationAgencyPricesService", new FixturePrices<>(agencyFilm));
            ReflectionTestUtils.setField(controller, "postPrintingProcessingPricesService", new FixturePrices<>(finishing));
        }
    }

    private record Breakdown(double paper, double printing, double lamination, double finishing, double rawTotal) {}
    private record Quote(double total, double unit, int capacity, int sheets, int density, int microns) {}
    private record HandlerResults(ExtendedModelMap html, Map<String, String> json) {}

    private record FixturePrices<T>(List<T> rows) implements PricesService<T> {
        public List<T> getAllPrice() { return rows; }
        public void savePrice(T row) { throw new UnsupportedOperationException(); }
        public T getPrice(int id) { throw new UnsupportedOperationException(); }
        public void deletePrice(int id) { throw new UnsupportedOperationException(); }
    }
}
