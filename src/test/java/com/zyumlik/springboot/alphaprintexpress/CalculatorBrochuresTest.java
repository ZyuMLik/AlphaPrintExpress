package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.controller.CalculatorController;
import com.zyumlik.springboot.alphaprintexpress.model.Calculator.CalculatorBrochures;
import com.zyumlik.springboot.alphaprintexpress.model.PaperPrices;
import com.zyumlik.springboot.alphaprintexpress.model.PostPrintingProcessing;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLamination;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLaminationAgency;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfPrinting;
import com.zyumlik.springboot.alphaprintexpress.service.PricesService.PricesService;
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
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@ResourceLock(Resources.LOCALE)
class CalculatorBrochuresTest {

    private static final String STAPLE = "Переплет скобой";
    private static final String SPRING = "Переплет мет. пруж";
    private static final String LOOSE = "Без сборки";
    private static final String LONG_SIDE = "longSide";
    private static final String SHORT_SIDE = "shortSide";
    private static final String CUT = "Резка";
    private static final String CREASE = "Биговка";
    private static final String PERFORATE = "Перфорация";
    private static final String SQUARE_SPINE = "Квадрачение корешка";
    private static final String NO_FILM = "Без ламинации";
    private static final String COVER_PAPER = "Synthetic cover paper";
    private static final String BLOCK_PAPER = "Synthetic block paper";
    private static final String COVER_FILM = "Synthetic cover film";
    private static final String BLOCK_FILM = "Synthetic block film";
    private static final double EPSILON = 1e-9;

    private static final Sheet STANDARD = new Sheet(324, 487);
    private static final Sheet SRA3 = new Sheet(320, 450);
    private static final List<PriceOfPrinting> PRINTING = List.of(printing("4+0", 11, 9, 4), printing("1+0", 5, 4, 2));
    private static final List<PriceOfPrinting> FREE_PRINTING = List.of(new PriceOfPrinting(), new PriceOfPrinting());
    private static final List<PaperPrices> PAPER = paperRates(1);
    // Keep the same paper identities and densities when isolating other costs.
    private static final List<PaperPrices> FREE_PAPER = paperRates(0);
    private static final List<PriceOfLamination> FILM = List.of(
            film(COVER_FILM, 32, 7), film(COVER_FILM, 52, 14),
            film(BLOCK_FILM, 32, 23), film(BLOCK_FILM, 52, 6));
    private static final List<PriceOfLaminationAgency> AGENCY_FILM = List.of(
            agencyFilm(COVER_FILM, 32, 5, 3), agencyFilm(COVER_FILM, 52, 11, 7),
            agencyFilm(BLOCK_FILM, 32, 16, 8), agencyFilm(BLOCK_FILM, 52, 4, 2));
    private static final List<PostPrintingProcessing> FINISHING = finishingRates(1, 1);
    private static final List<PostPrintingProcessing> FREE_FINISHING = finishingRates(0, 0);
    private static final List<PostPrintingProcessing> SPRING_ONLY = finishingRates(0, 1);

    // Capacity of each sheet is hand-counted with 7.5 mm off each dimension and 3 mm on the open size.
    // A6 long: 213×151 mm; 324×487 gives max(1×3, 2×2), and 300×400 gives max(1×2, 1×1).
    // A5 long: 299×213 mm; A5 short: 151×423 mm. Both fit twice on 324×487.
    // A4 long: 423×300 mm; only the rotated layout fits on 324×487.
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            A6 long side                    | 105 | 148 | longSide  | 320 | 450 | 324 | 487 | 4 | 4
            A6 short side                   | 105 | 148 | shortSide | 324 | 487 | 320 | 450 | 4 | 4
            A6 cover limits the layout      | 105 | 148 | longSide  | 300 | 400 | 324 | 487 | 2 | 4
            A6 block limits the layout      | 105 | 148 | longSide  | 324 | 487 | 300 | 400 | 4 | 2
            A5 long side                    | 148 | 210 | longSide  | 324 | 487 | 320 | 450 | 2 | 2
            A5 short side                   | 148 | 210 | shortSide | 324 | 487 | 320 | 450 | 2 | 2
            A4 long side must rotate        | 210 | 297 | longSide  | 324 | 487 | 320 | 450 | 1 | 1
            A4 short side cannot fit        | 210 | 297 | shortSide | 324 | 487 | 320 | 450 | 0 | 0
            A4 landscape long side          | 297 | 210 | longSide  | 324 | 487 | 320 | 450 | 1 | 1
            A4 landscape short side         | 297 | 210 | shortSide | 324 | 487 | 320 | 450 | 0 | 0
            Custom long side fits           | 123 | 177 | longSide  | 280 | 350 | 280 | 350 | 1 | 1
            Custom unknown side acts short  | 123 | 177 | unknown   | 280 | 350 | 280 | 350 | 0 | 0
            """)
    void opensStapledBrochureAndUsesSmallerSheetCapacity(String name, int width, int height, String side,
                                                        int coverWidth, int coverHeight, int blockWidth,
                                                        int blockHeight, int coverCapacity, int blockCapacity) {
        var cover = new Sheet(coverWidth, coverHeight);
        var block = new Sheet(blockWidth, blockHeight);
        var brochure = brochure(STAPLE, side, width, height, 5, 4, cover, block);

        assertAll(
                () -> assertEquals(coverCapacity, brochure(STAPLE, side, width, height, 5, 4, cover, cover).cutting()),
                () -> assertEquals(blockCapacity, brochure(STAPLE, side, width, height, 5, 4, block, block).cutting()),
                () -> assertEquals(Math.min(coverCapacity, blockCapacity), brochure.cutting())
        );
    }

    // The open 100×140 brochure needs 203×143 mm. Sheets 210×151 and 211×150 each lose one fit.
    @ParameterizedTest(name = "sheet {0}×{1}, inherited marks {2}")
    @CsvSource({"211, 151, 0, 1", "211, 151, 1000, 1", "210, 151, 0, 0", "211, 150, 0, 0"})
    void usesFixedMarksAndMarginsRegardlessOfInheritedMarks(int width, int height, double marks, int expected) {
        var sheet = new Sheet(width, height);
        var brochure = brochure(STAPLE, LONG_SIDE, 100, 140, 1, 4, sheet, sheet);
        brochure.setCutMarksDistance(marks);

        assertEquals(expected, brochure.cutting());
    }

    @ParameterizedTest(name = "run {0} uses {1} cover and block sheets")
    @CsvSource({"4, 1", "5, 2", "1, 1", "0, 0", "-1, 1", "-4, -1"})
    void countsWholeOrPartialSheetsForStaplingIncludingInvalidRuns(int run, int sheets) {
        var brochure = stapled(run, 4);

        assertEquals(4, brochure.cutting());
        assertEquals(sheets, brochure.quantityOfSheetsCover());
        assertEquals(sheets, brochure.quantityOfSheetsBlock());
    }

    @ParameterizedTest(name = "stapled block {0} pages becomes {1}")
    @CsvSource({"2, 4, 2", "4, 4, 2", "5, 8, 4", "8, 8, 4", "0, 0, 0", "-1, 4, 2", "-4, -4, -2"})
    void roundsStapledBlockPagesSeparatelyFromCover(int pages, int normalizedPages, int blockSheets) {
        var brochure = stapled(5, pages);

        assertEquals(2, brochure.quantityOfSheetsCover());
        assertEquals(blockSheets, brochure.quantityOfSheetsBlock());
        assertEquals(normalizedPages, brochure.getQuantityPagesOfBlock());
        assertEquals(2, brochure.quantityOfSheetsCover());
    }

    // For 100×200 on 324×400, three flat products fit. The adjusted cover capacity is two.
    @ParameterizedTest(name = "{0}, run {1}, block {2} pages")
    @CsvSource(delimiter = '|', value = {
            SPRING + " | 2 | 5  | 6 | 1 | 2", SPRING + " | 3 | 6 | 6 | 2 | 3",
            LOOSE + "  | 2 | 5  | 6 | 1 | 2", LOOSE + "  | 3 | 6 | 6 | 2 | 3",
            SPRING + " | 2 | -1 | 0 | 1 | 0", LOOSE + "  | 2 | -1 | 0 | 1 | 0"
    })
    void roundsFlatBlockPagesToEvenAndRoundsUpPartialBlockSheets(String method, int run, int pages,
                                                                int normalizedPages, int coverSheets,
                                                                int blockSheets) {
        var sheet = new Sheet(324, 400);
        var brochure = brochure(method, LONG_SIDE, 100, 200, run, pages, sheet, sheet);

        assertEquals(3, brochure.cutting());
        assertEquals(coverSheets, brochure.quantityOfSheetsCover());
        assertEquals(blockSheets, brochure.quantityOfSheetsBlock());
        assertEquals(normalizedPages, brochure.getQuantityPagesOfBlock());
    }

    @ParameterizedTest
    @ValueSource(strings = {SPRING, LOOSE})
    void flatBlockUsesTwoPagesPerSheetWhenOnlyOneProductFits(String method) {
        var sheet = new Sheet(300, 400);
        var brochure = brochure(method, LONG_SIDE, 210, 297, 2, 5, sheet, sheet);

        assertEquals(1, brochure.cutting());
        assertEquals(2, brochure.quantityOfSheetsCover());
        assertEquals(6, brochure.quantityOfSheetsBlock());
        assertEquals(6, brochure.getQuantityPagesOfBlock());
    }

    @ParameterizedTest(name = "cover is the non-fitting part: {0}, sheet side {1}")
    @CsvSource({"true, 100", "false, 100", "true, 0", "false, 0"})
    void returnsZeroBeforeReadingTariffsWhenEitherPartCannotFit(boolean coverCannotFit, int side) {
        var small = new Sheet(side, side);
        var brochure = brochure(STAPLE, LONG_SIDE, 105, 148, 3, 4,
                coverCannotFit ? small : STANDARD, coverCannotFit ? STANDARD : small);

        assertAll(
                () -> assertEquals(0, brochure.cutting()),
                () -> assertEquals(0, brochure.quantityOfSheetsCover()),
                () -> assertEquals(0, brochure.quantityOfSheetsBlock()),
                () -> assertEquals(0.0, brochure.price(List.of(), List.of(), List.of(), List.of()))
        );
    }

    @Test
    void zeroProductWidthStillProducesCapacity() {
        var brochure = brochure(STAPLE, LONG_SIDE, 0, 148, 1, 4, STANDARD, STANDARD);

        // Open dimensions 3×151 mm. The two grids hold 105×3 and 2×159.
        assertEquals(318, brochure.cutting());
        assertEquals(1, brochure.quantityOfSheetsCover());
    }

    @Test
    void inheritedOverallSheetCountDoesNotUseTheBrochureRun() {
        var brochure = stapled(5, 8);

        assertEquals(5, brochure.getQuantityOfProduct());
        assertEquals(2, brochure.quantityOfSheetsCover());
        assertEquals(4, brochure.quantityOfSheetsBlock());
        assertEquals(0, brochure.quantityOfSheets());
    }

    static Stream<Arguments> completeOrders() {
        return Stream.of(
                // Paper 3×13 + 6×5; printing 3×11 + 6×8; film 3×7 + 6×6.
                // Per copy finishing: 3×0.17 + 3×0.29 + 2×0.41 + 0.63 = 2.83.
                Arguments.of("A6 staple, squared spine", new Order(STAPLE, LONG_SIDE, 105, 148, 5, 5,
                                new Sheet(300, 400), STANDARD, 240, 82, "4+0", "1+1", "general", true, true, true),
                        new ExpectedOrder(2, 4, 2, 3, 6, 8, 250, 80, 32, 52,
                                69, 81, 57, 14.15, 221.15, "221,15", "44.23")),
                // Paper 4×8 + 32×6; printing 4×(4+2) + 32×(4+4); film 4×5 + 32×2.
                // Per copy finishing: 9×0.17 + 14.8×1.70 (spring #9) + 18×0.11 = 28.67.
                Arguments.of("A5 spring, agency", new Order(SPRING, SHORT_SIDE, 148, 210, 7, 31,
                                STANDARD, SRA3, 240, 118, "4+1", "4+4", "agency", true, true, false),
                        new ExpectedOrder(4, 4, 4, 4, 32, 32, 250, 120, 32, 52,
                                224, 280, 84, 200.69, 788.69, "788,69", "112.67")),
                // Paper 2×27 + 3×9; printing 2×5 + 3×22; film 3×6 on block only.
                // Per copy finishing: 5×0.17 = 0.85.
                Arguments.of("custom, loose", new Order(LOOSE, LONG_SIDE, 100, 200, 3, 5,
                                new Sheet(324, 400), STANDARD, 185, 118, "1+0", "4+4", "general",
                                false, true, false),
                        new ExpectedOrder(3, 6, 3, 2, 3, 6, 180, 120, 40, 52,
                                81, 76, 18, 2.55, 177.55, "177,55", "59.18"))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("completeOrders")
    void calculatesEachComponentRawTotalAndMvcDisplay(String name, Order order, ExpectedOrder expected) {
        var brochure = order.calculator();
        var film = order.priceType().equals("agency") ? convertedAgencyFilm() : FILM;
        var cover = order.calculator();
        var block = order.calculator();
        order.cover().applyToBlock(cover);
        order.block().applyToCover(block);

        assertAll(
                () -> assertEquals(expected.coverCapacity(), cover.cutting()),
                () -> assertEquals(expected.blockCapacity(), block.cutting()),
                () -> assertEquals(expected.capacity(), brochure.cutting()),
                () -> assertEquals(expected.coverSheets(), brochure.quantityOfSheetsCover()),
                () -> assertEquals(expected.blockSheets(), brochure.quantityOfSheetsBlock()),
                () -> assertEquals(expected.pages(), brochure.getQuantityPagesOfBlock()),
                () -> assertEquals(expected.paper(),
                        withoutFilm(order.calculator()).price(FREE_PRINTING, PAPER, List.of(), FREE_FINISHING),
                        EPSILON, "paper"),
                () -> assertEquals(expected.printing(),
                        withoutFilm(order.calculator()).price(PRINTING, FREE_PAPER, List.of(), FREE_FINISHING),
                        EPSILON, "printing"),
                () -> assertEquals(expected.film(),
                        order.calculator().price(FREE_PRINTING, FREE_PAPER, film, FREE_FINISHING),
                        EPSILON, "lamination"),
                () -> assertEquals(expected.finishing(),
                        withoutFilm(order.calculator()).price(FREE_PRINTING, FREE_PAPER, List.of(), FINISHING),
                        EPSILON, "finishing")
        );

        assertEquals(expected.rawTotal(), brochure.price(PRINTING, PAPER, film, FINISHING), EPSILON);
        var model = quoteFromMvc(order.calculator(), Locale.US);
        assertAll(
                () -> assertEquals(expected.coverDensity(), brochure.getDensityCover()),
                () -> assertEquals(expected.blockDensity(), brochure.getDensityBlock()),
                () -> assertEquals(expected.coverMicrons(), brochure.getMicronsCover()),
                () -> assertEquals(expected.blockMicrons(), brochure.getMicronsBlock()),
                () -> assertEquals(expected.displayedTotal(), model.get("price")),
                () -> assertEquals(expected.displayedUnit(), model.get("pricePerProduct"))
        );
    }

    // With an 80 g/m² block the index is pages/2+2. Exercise each inclusive cutoff and its successor.
    // At 200 mm binding length the selected rates are multiplied by 20 cm.
    @ParameterizedTest(name = "{0} pages, spring charge {1}")
    @CsvSource({"96, 22", "98, 34", "136, 34", "138, 42", "196, 42", "198, 56", "236, 56", "238, 66",
            "326, 66", "328, 76", "356, 76", "358, 88", "396, 88", "398, 102", "496, 102", "498, 118",
            "556, 118", "558, 134", "656, 134", "658, 164"})
    void selectsSpringSizeAtEveryCutoffIncludingUnsuffixedFallback(int pages, double expected) {
        var brochure = brochure(SPRING, LONG_SIDE, 100, 200, 1, pages, STANDARD, STANDARD);
        brochure.setDensityBlock(80);

        assertEquals(expected, brochure.price(FREE_PRINTING, FREE_PAPER, List.of(), SPRING_ONLY), EPSILON);
    }

    @ParameterizedTest(name = "requested density {0}, binding side {2}")
    @CsvSource({"82, 80, longSide, 22", "82, 80, shortSide, 11",
            "118, 120, longSide, 34", "118, 120, shortSide, 17"})
    void springCostUsesNormalizedDensityAndBindingLength(int requestedDensity, int expectedDensity,
                                                           String side, double expected) {
        var brochure = brochure(SPRING, side, 100, 200, 1, 32, STANDARD, STANDARD);
        brochure.setDensityBlock(requestedDensity);

        // 32/2 + 2 = 18 for 80 g/m² (#6); floor(32/0.6 + 2) = 55 otherwise (#9).
        assertEquals(expected, brochure.price(FREE_PRINTING, FREE_PAPER, List.of(), SPRING_ONLY), EPSILON);
        assertEquals(expectedDensity, brochure.getDensityBlock());
    }

    @ParameterizedTest(name = "sheet height {0}, inherited factor {1}")
    @CsvSource({"487, 2.5", "488, 2.5", "488, 1"})
    void longSheetChangesNeitherRatesNorFinishingAtSameCapacity(int height, double factor) {
        var sheet = new Sheet(324, height);
        var brochure = brochure(STAPLE, LONG_SIDE, 105, 148, 4, 4, sheet, sheet);
        brochure.setMultiplicationFactorForLongSheets(factor);
        brochure.setNameLaminationCover(COVER_FILM);
        brochure.setNameLaminationBlock(BLOCK_FILM);

        assertEquals(1, brochure.quantityOfSheetsCover());
        assertEquals(1, brochure.quantityOfSheetsBlock());
        // 18 paper + 21 print + 13 film + 4 × 1.74 finishing.
        assertEquals(58.96, brochure.price(PRINTING, PAPER, FILM, FINISHING), EPSILON);
    }

    @Test
    void missingSecondPrintingRowFailsEvenWithBothPartsInColor() {
        var brochure = stapled(4, 4);
        brochure.setChromaBlock("4+4");

        assertThrows(IndexOutOfBoundsException.class,
                () -> brochure.price(List.of(PRINTING.get(0)), PAPER, List.of(), FINISHING));
    }

    @ParameterizedTest(name = "missing paper for cover: {0}")
    @ValueSource(booleans = {true, false})
    void missingPaperForEitherPartFails(boolean cover) {
        var brochure = stapled(4, 4);
        if (cover) {
            brochure.setNamePaperCover("Missing paper");
        } else {
            brochure.setNamePaperBlock("Missing paper");
        }

        assertThrows(IndexOutOfBoundsException.class, () -> brochure.price(PRINTING, PAPER, List.of(), FINISHING));
    }

    @ParameterizedTest(name = "missing film on cover: {0}")
    @ValueSource(booleans = {true, false})
    void missingFilmForEitherPartFails(boolean cover) {
        var brochure = stapled(4, 4);
        if (cover) {
            brochure.setNameLaminationCover(COVER_FILM);
        } else {
            brochure.setNameLaminationBlock(BLOCK_FILM);
        }

        assertThrows(IndexOutOfBoundsException.class, () -> brochure.price(PRINTING, PAPER, List.of(), FINISHING));
    }

    @ParameterizedTest(name = "{0}, missing {1}")
    @CsvSource(delimiter = '|', value = {
            STAPLE + " | " + CUT, STAPLE + " | " + CREASE, STAPLE + " | " + STAPLE,
            STAPLE + " | " + SQUARE_SPINE, SPRING + " | " + PERFORATE,
            SPRING + " | " + SPRING + " №6", LOOSE + " | " + CUT
    })
    void missingRequiredFinishingRateFails(String method, String missing) {
        var brochure = brochure(method, LONG_SIDE, 105, 148, 4, 4, STANDARD, STANDARD);
        brochure.setPostPrintingProcessing(List.of(SQUARE_SPINE));
        var rates = FINISHING.stream().filter(row -> !row.getName().equals(missing)).toList();

        assertThrows(IndexOutOfBoundsException.class, () -> brochure.price(PRINTING, PAPER, List.of(), rates));
    }

    @Test
    void unknownAssemblyChargesSheetCostsWithNoFinishing() {
        var sheet = new Sheet(324, 400);
        var brochure = brochure("Unknown assembly", LONG_SIDE, 100, 200, 3, 5, sheet, sheet);

        assertEquals(3, brochure.cutting());
        assertEquals(1, brochure.quantityOfSheetsCover());
        assertEquals(2, brochure.quantityOfSheetsBlock());
        // 1×(13+11) + 2×(5+10); the unknown assembly makes no finishing lookup.
        assertEquals(54.0, brochure.price(PRINTING, PAPER, List.of(), List.of()));
        assertEquals(6, brochure.getQuantityPagesOfBlock());
    }

    @ParameterizedTest(name = "unknown color mode on cover: {0}")
    @CsvSource({"true, 10", "false, 11"})
    void unknownColorModeCostsZeroForOnlyTheAffectedPart(boolean cover, double expected) {
        var brochure = stapled(4, 4);
        if (cover) {
            brochure.setChromaCover("unknown");
        } else {
            brochure.setChromaBlock("unknown");
        }

        assertEquals(expected, brochure.price(PRINTING, FREE_PAPER, List.of(), FREE_FINISHING));
    }

    @ParameterizedTest(name = "missing assembly method: {0}")
    @ValueSource(booleans = {true, false})
    void missingAssemblyMethodOrSideThrows(boolean methodMissing) {
        var brochure = stapled(4, 4);
        if (methodMissing) {
            brochure.setMethodOfAssembly(null);
        } else {
            brochure.setSideOfAssembly(null);
        }

        assertThrows(NullPointerException.class, brochure::cutting);
    }

    @Test
    void unknownPriceTypeKeepsStandardPaperAndPrintButUsesAgencyFilm() {
        var brochure = stapled(4, 4);
        brochure.setPriceType("unknown");
        brochure.setNameLaminationCover(COVER_FILM);

        // 18 paper + 21 print + 5 agency film + 6.96 finishing.
        var model = quoteFromMvc(brochure, Locale.US);
        assertEquals("50,96", model.get("price"));
        assertEquals("12.74", model.get("pricePerProduct"));
    }

    @ParameterizedTest(name = "run {0}, block pages {1}, zero total")
    @CsvSource({"0, 4", "4, 0"})
    void zeroRunOrZeroBlockPagesProducesZeroMvcQuote(int run, int pages) {
        var model = quoteFromMvc(stapled(run, pages), Locale.US);

        assertEquals("0,00", model.get("price"));
        assertEquals("0.00", model.get("pricePerProduct"));
    }

    @Test
    void mvcFormatsUnitUsingJvmLocaleAndKeepsRawOrderTotal() {
        var brochure = brochure(LOOSE, LONG_SIDE, 100, 200, 3, 5, new Sheet(324, 400), STANDARD);
        brochure.setDensityCover(185);
        brochure.setDensityBlock(118);
        brochure.setChromaCover("1+0");
        brochure.setChromaBlock("4+4");
        brochure.setNameLaminationBlock(BLOCK_FILM);

        // 177.55 / 3 is 59.1833…; multiplying displayed 59.18 by three would give 177.54.
        var model = quoteFromMvc(brochure, Locale.forLanguageTag("ru-RU"));
        assertEquals("177,55", model.get("price"));
        assertEquals("59,18", model.get("pricePerProduct"));
    }

    private static CalculatorBrochures stapled(int run, int pages) {
        return brochure(STAPLE, LONG_SIDE, 105, 148, run, pages, STANDARD, STANDARD);
    }

    private static CalculatorBrochures brochure(String method, String side, int width, int height, int run,
                                                int pages, Sheet cover, Sheet block) {
        var brochure = new CalculatorBrochures();
        brochure.setMethodOfAssembly(method);
        brochure.setSideOfAssembly(side);
        brochure.setWidthProduct(width);
        brochure.setHeightProduct(height);
        brochure.setQuantityOfProduct(run);
        brochure.setQuantityPagesOfBlock(pages);
        cover.applyToCover(brochure);
        block.applyToBlock(brochure);
        brochure.setPriceType("general");
        brochure.setNamePaperCover(COVER_PAPER);
        brochure.setNamePaperBlock(BLOCK_PAPER);
        brochure.setDensityCover(240);
        brochure.setDensityBlock(82);
        brochure.setChromaCover("4+0");
        brochure.setChromaBlock("1+1");
        brochure.setMicronsCover(40);
        brochure.setMicronsBlock(50);
        return withoutFilm(brochure);
    }

    private static CalculatorBrochures withoutFilm(CalculatorBrochures brochure) {
        brochure.setNameLaminationCover(NO_FILM);
        brochure.setNameLaminationBlock(NO_FILM);
        return brochure;
    }

    private static List<PriceOfLamination> convertedAgencyFilm() {
        return AGENCY_FILM.stream().map(PriceOfLaminationAgency::priceOfLaminationAgencyConvertToPriceOfLamination)
                .toList();
    }

    private static ExtendedModelMap quoteFromMvc(CalculatorBrochures brochure, Locale locale) {
        var controller = new CalculatorController();
        ReflectionTestUtils.setField(controller, "printingPricesService", new FixturePrices<>(PRINTING));
        ReflectionTestUtils.setField(controller, "paperPricesService", new FixturePrices<>(PAPER));
        ReflectionTestUtils.setField(controller, "laminationPricesService", new FixturePrices<>(FILM));
        ReflectionTestUtils.setField(controller, "laminationAgencyPricesService", new FixturePrices<>(AGENCY_FILM));
        ReflectionTestUtils.setField(controller, "postPrintingProcessingPricesService", new FixturePrices<>(FINISHING));

        var originalLocale = Locale.getDefault(Locale.Category.FORMAT);
        var model = new ExtendedModelMap();
        try {
            Locale.setDefault(Locale.Category.FORMAT, locale);
            assertEquals("calculator/calculator-prices-brochures", controller.calculatorPricesResultBrochures(brochure, model));
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, originalLocale);
        }
        return model;
    }

    private static PriceOfPrinting printing(String chroma, int firstRate, int fiveSheetsRate, int agencyRate) {
        var row = new PriceOfPrinting();
        row.setChroma(chroma);
        row.setCirculationUpTo1(firstRate);
        row.setCirculationUpTo5(fiveSheetsRate);
        row.setCirculationUpTo1000(agencyRate);
        return row;
    }

    private static List<PaperPrices> paperRates(int factor) {
        return List.of(paper(COVER_PAPER, 180, 27 * factor, 22 * factor),
                paper(COVER_PAPER, 250, 13 * factor, 8 * factor),
                paper(BLOCK_PAPER, 80, 5 * factor, 3 * factor),
                paper(BLOCK_PAPER, 120, 9 * factor, 6 * factor));
    }

    private static PaperPrices paper(String name, int density, int standard, int agency) {
        var row = new PaperPrices();
        row.setName(name);
        row.setDensity(density);
        row.setPrice(standard);
        row.setPriceAgency(agency);
        return row;
    }

    private static PriceOfLamination film(String name, int microns, int rate) {
        var row = new PriceOfLamination();
        row.setName(name);
        row.setMicrons(microns);
        row.setCirculationUpTo1(rate);
        return row;
    }

    private static PriceOfLaminationAgency agencyFilm(String name, int microns, int rate, int twentyFiveSheetsRate) {
        var row = new PriceOfLaminationAgency();
        row.setName(name);
        row.setMicrons(microns);
        row.setCirculationUpTo1(rate);
        row.setCirculationUpTo25(twentyFiveSheetsRate);
        return row;
    }

    private static List<PostPrintingProcessing> finishingRates(int operationsFactor, int springsFactor) {
        var operations = Stream.of(finishing(CUT, 0.17 * operationsFactor),
                finishing(CREASE, 0.29 * operationsFactor), finishing(STAPLE, 0.41 * operationsFactor),
                finishing(SQUARE_SPINE, 0.63 * operationsFactor), finishing(PERFORATE, 0.11 * operationsFactor));
        var springs = Stream.of(
                finishing(SPRING + " №6", 1.10 * springsFactor), finishing(SPRING + " №9", 1.70 * springsFactor),
                finishing(SPRING + " №12", 2.10 * springsFactor), finishing(SPRING + " №14", 2.80 * springsFactor),
                finishing(SPRING + " №19", 3.30 * springsFactor), finishing(SPRING + " №22", 3.80 * springsFactor),
                finishing(SPRING + " №25", 4.40 * springsFactor), finishing(SPRING + " №28", 5.10 * springsFactor),
                finishing(SPRING + " №32", 5.90 * springsFactor), finishing(SPRING + " №38", 6.70 * springsFactor),
                finishing(SPRING, 8.20 * springsFactor));
        return Stream.concat(operations, springs).toList();
    }

    private static PostPrintingProcessing finishing(String name, double rate) {
        var row = new PostPrintingProcessing();
        row.setName(name);
        row.setPrice(rate);
        return row;
    }

    private record Sheet(int width, int height) {
        void applyToCover(CalculatorBrochures brochure) {
            brochure.setWidthPaperCover(width);
            brochure.setHeightPaperCover(height);
        }

        void applyToBlock(CalculatorBrochures brochure) {
            brochure.setWidthPaperBlock(width);
            brochure.setHeightPaperBlock(height);
        }
    }

    private record Order(String method, String side, int width, int height, int run, int pages, Sheet cover,
                         Sheet block, int coverDensity, int blockDensity, String coverChroma, String blockChroma,
                         String priceType, boolean coverFilm, boolean blockFilm, boolean squareSpine) {
        CalculatorBrochures calculator() {
            var brochure = brochure(method, side, width, height, run, pages, cover, block);
            brochure.setDensityCover(coverDensity);
            brochure.setDensityBlock(blockDensity);
            brochure.setChromaCover(coverChroma);
            brochure.setChromaBlock(blockChroma);
            brochure.setPriceType(priceType);
            brochure.setNameLaminationCover(coverFilm ? COVER_FILM : NO_FILM);
            brochure.setNameLaminationBlock(blockFilm ? BLOCK_FILM : NO_FILM);
            brochure.setPostPrintingProcessing(squareSpine ? List.of(SQUARE_SPINE) : List.of());
            return brochure;
        }
    }

    private record ExpectedOrder(int coverCapacity, int blockCapacity, int capacity, int coverSheets, int blockSheets,
                                 int pages, int coverDensity, int blockDensity, int coverMicrons, int blockMicrons,
                                 double paper, double printing, double film, double finishing, double rawTotal,
                                 String displayedTotal, String displayedUnit) {}

    private record FixturePrices<T>(List<T> rows) implements PricesService<T> {
        public List<T> getAllPrice() { return rows; }
        public void savePrice(T row) { throw new UnsupportedOperationException(); }
        public T getPrice(int id) { throw new UnsupportedOperationException(); }
        public void deletePrice(int id) { throw new UnsupportedOperationException(); }
    }
}
