package com.zyumlik.springboot.alphaprintexpress.calculator.v2.config;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorTechnologySnapshot;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorTechnologySource;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffLookup;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CompatibilityProfile;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FinishedOrderMass;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.OrderCalculator;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.ProductionPlanner;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.RollLaminationEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.DensityStatus.CONFIRMED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.DensityStatus.ESTIMATED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.Surface.MATTE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.Surface.UNSPECIFIED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.AS_GIVEN;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.ROTATED_90;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CalculatorTechnologyConfigurationTest {
    private static final String PREFIX = "ape.calculator-v2.technology.";
    private static final ApplicationContextRunner CONTEXT = new ApplicationContextRunner()
            .withUserConfiguration(CalculatorTechnologyConfiguration.class);
    private static final CalculationIssue MISSING_RATE = new CalculationIssue(CalculationIssue.Code.MISSING_RATE,
            Optional.of("tariffs"), Map.of());

    @Test
    void publishesAllFifteenApprovedPositionsAndTrustedDefaults() {
        CONTEXT.run(context -> {
            var source = context.getBean(CalculatorTechnologySource.class);
            var snapshot = source.snapshot();
            assertSame(snapshot, source.snapshot());
            assertSame(CompatibilityProfile.CALCULATOR_1_0, snapshot.compatibilityProfile());
            assertSame(PricingEngine.LongSheetProfile.DEFAULT, snapshot.longSheetProfile());
            assertEquals(sheet("324", "487"), snapshot.defaultSheet());
            assertEquals(sheet("324", "650"), snapshot.longSheet());
            assertEquals(d("3"), snapshot.standardCutIntervalMm());
            assertEquals(d("2.5"), snapshot.businessCardCutIntervalMm());
            assertEquals(d("2"), snapshot.nominalBleedMm());

            var catalog = snapshot.rollCatalog().orElseThrow();
            var ordinary = Map.of(32, List.of(330, 305), 75, List.of(330, 305), 125, List.of(305), 250, List.of(305));
            for (var surface : List.of(MATTE, LaminateSpecification.Surface.GLOSSY)) {
                ordinary.forEach((thickness, widths) -> {
                    var rows = catalog.stream().filter(row -> row.material().surface() == surface
                            && row.material().roll().thicknessMicrons() == thickness).toList();
                    assertEquals(widths, rows.stream().map(row -> row.material().roll().widthMm().intValueExact()).toList());
                    assertEquals(0, rows.get(0).priority());
                    if (rows.size() == 2) {
                        assertEquals(1, rows.get(1).priority());
                    }
                });
            }
            var special = Map.of("silk-feel", 28, "silk-feel-ultra-bond", 42, "holographic", 28);
            var specialCatalog = catalog.stream().map(ProductionPlanner.AvailableRoll::material)
                    .filter(material -> material.surface() == UNSPECIFIED).toList();
            assertEquals(special, specialCatalog.stream().collect(Collectors.toMap(
                    material -> material.roll().materialKey(), material -> material.roll().thicknessMicrons())));
            assertTrue(specialCatalog.stream().allMatch(material -> material.roll().widthMm().equals(d("330"))));
            assertEquals(Set.of(new OrderCalculator.RollWidths(d("330"), d("330"))),
                    Set.copyOf(snapshot.specialWidths().values()));
            assertEquals(special.keySet(), snapshot.specialWidths().keySet().stream()
                    .map(film -> film.specialMaterialKey().orElseThrow()).collect(Collectors.toSet()));
            assertEquals(Map.of("silk-feel", "Рулонная Silk Feel",
                            "silk-feel-ultra-bond", "Рулонная Silk Feel Ultra Bond",
                            "holographic", "Рулонная голографическая"),
                    snapshot.specialFilmTariffNames().entrySet().stream().collect(Collectors.toMap(
                            entry -> entry.getKey().specialMaterialKey().orElseThrow(), Map.Entry::getValue)));
            assertEquals(15, catalog.size());
            assertTrue(catalog.stream().allMatch(row -> row.material().lengthMetres().isEmpty()
                    && row.material().manufacturer().isEmpty() && row.material().supplier().isEmpty()));
            assertThrows(UnsupportedOperationException.class, () -> catalog.remove(0));
            assertThrows(UnsupportedOperationException.class, () -> snapshot.specialWidths().clear());
            assertThrows(UnsupportedOperationException.class, () -> snapshot.specialFilmTariffNames().clear());
        });
    }

    @ParameterizedTest
    @CsvSource({"324,487,AS_GIVEN", "487,324,ROTATED_90", "320,450,AS_GIVEN", "330,700,AS_GIVEN", "487,487.0,AS_GIVEN"})
    void feedsShortEdgeFirstFromPhysicalDimensions(String width, String height, LayoutInput.Orientation expected) {
        CONTEXT.run(context -> {
            var snapshot = context.getBean(CalculatorTechnologySource.class).snapshot();
            var physical = sheet(width, height);
            assertEquals(List.of(expected), snapshot.technologyFor(physical).laminationFeeds().orElseThrow());
            assertEquals(Set.of(AS_GIVEN, ROTATED_90), snapshot.productOrientations(Optional.empty()));
            assertEquals(Set.of(ROTATED_90), snapshot.productOrientations(Optional.of(ROTATED_90)));
        });
    }

    @Test
    void permitsAnotherTrustedFeedPolicyAndAConfiguredDefaultSheet() {
        CONTEXT.withPropertyValues(PREFIX + "feed-policy=LONG_EDGE_FIRST", PREFIX + "default-sheet-height-mm=470")
                .run(context -> {
                    var snapshot = context.getBean(CalculatorTechnologySource.class).snapshot();
                    assertEquals(sheet("324", "470"), snapshot.defaultSheet());
                    assertEquals(List.of(ROTATED_90), snapshot.technologyFor(sheet("324", "487"))
                            .laminationFeeds().orElseThrow());
                    assertEquals(List.of(AS_GIVEN), snapshot.technologyFor(sheet("487", "324"))
                            .laminationFeeds().orElseThrow());
                    assertEquals(List.of(AS_GIVEN), snapshot.technologyFor(sheet("330", "330"))
                            .laminationFeeds().orElseThrow());
                });
    }

    @Test
    void technologySourceCanBeReplacedByAnotherServerBean() {
        CONTEXT.withPropertyValues(PREFIX + "catalog-state=EMPTY").run(builtIn -> {
            var alternate = builtIn.getBean(CalculatorTechnologySource.class);
            CONTEXT.withBean(CalculatorTechnologySource.class, () -> alternate).run(context -> {
                var selected = context.getBean(CalculatorTechnologySource.class);
                assertSame(alternate, selected);
                assertEquals(Optional.of(List.of()), selected.snapshot().rollCatalog());
            });
        });
    }

    @ParameterizedTest
    @CsvSource({"UNKNOWN,ROLL_CATALOG_UNAVAILABLE,DATA_UNAVAILABLE", "EMPTY,NO_COMPATIBLE_ROLL,INFEASIBLE"})
    void distinguishesUnknownCatalogFromConfirmedEmptyCatalog(String state, CalculationIssue.Code code,
                                                               ProductionPlanner.FailureKind kind) {
        CONTEXT.withPropertyValues(PREFIX + "catalog-state=" + state).run(context -> {
            var snapshot = context.getBean(CalculatorTechnologySource.class).snapshot();
            assertEquals(state.equals("EMPTY") ? Optional.of(List.of()) : Optional.empty(), snapshot.rollCatalog());
            var result = calculate(snapshot, standardFilm(125), snapshot.defaultSheet(), Optional.empty());
            var failure = assertInstanceOf(OrderCalculator.NoPlan.class, result.production());
            assertEquals(List.of(code), failure.issues().stream().map(CalculationIssue::code).toList());
            assertEquals(Optional.of(kind), failure.failureKind());
            assertInstanceOf(OrderCalculator.Planned.class, result.commercial().orElseThrow());
        });
    }

    @Test
    void exactSra3MaterialNamesAreConfigurableThroughTheTechnologySnapshot() {
        CONTEXT.run(context -> assertEquals(Set.of("Color Copy/Colotech", "С/к плёнка белая и прозрачная",
                        "С/к плёнка мат серебро",
                "Пластик белый Синк", "Пластик прозрачный Кернау"),
                context.getBean(CalculatorTechnologySource.class).snapshot().sra3MaterialNames()));
        CONTEXT.withPropertyValues(PREFIX + "sra3-material-names[0]=Синтетический материал")
                .run(context -> assertEquals(Set.of("Синтетический материал"),
                        context.getBean(CalculatorTechnologySource.class).snapshot().sra3MaterialNames()));
        CONTEXT.withPropertyValues(PREFIX + "sra3-material-names[0]= ")
                .run(context -> assertNotNull(context.getStartupFailure()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"film-density-grams-per-cubic-centimetre=0", "film-density-grams-per-cubic-centimetre=-1",
            "default-sheet-width-mm=0", "long-sheet-width-mm=0", "long-sheet-height-mm=-1", "nominal-bleed-mm=-1", "unknown-setting=1", "feed-policy=sideways",
            "material-details.matte-125-305.areal-density-gsm=112", "material-details.matte-125-305.length-metres=0",
            "material-details.unknown.length-metres=1", "special-film-tariff-names.unknown=synthetic",
            "special-film-tariff-names.silk-feel="})
    void invalidOrIncompleteConfigurationFailsAtStartup(String property) {
        CONTEXT.withPropertyValues(PREFIX + property).run(context -> assertNotNull(context.getStartupFailure()));
    }

    @ParameterizedTest
    @CsvSource({"28,30.8", "32,35.2", "42,46.2", "75,82.5", "125,137.5", "250,275"})
    void estimatesEveryMaterialOfTheSameThicknessEqually(int thickness, String expected) {
        CONTEXT.run(context -> {
            var catalog = context.getBean(CalculatorTechnologySource.class).snapshot().rollCatalog().orElseThrow();
            var matching = catalog.stream().map(ProductionPlanner.AvailableRoll::material)
                    .filter(material -> material.roll().thicknessMicrons() == thickness).toList();
            assertTrue(matching.size() >= 1);
            matching.forEach(material -> {
                var density = material.arealDensity().orElseThrow();
                assertEquals(0, d(expected).compareTo(density.gramsPerSquareMetre()));
                assertEquals(ESTIMATED, density.status());
            });
        });
    }

    @Test
    void overridesOnlyTheNamedMaterialAndSupportsConfiguringTheEstimate() {
        CONTEXT.withPropertyValues(PREFIX + "film-density-grams-per-cubic-centimetre=1.2",
                PREFIX + "material-details.matte-125-305.length-metres=123",
                PREFIX + "material-details.matte-125-305.areal-density-gsm=140",
                PREFIX + "material-details.matte-125-305.density-status=CONFIRMED",
                PREFIX + "material-details.matte-125-305.density-source=synthetic sample")
                .run(context -> {
                    var catalog = context.getBean(CalculatorTechnologySource.class).snapshot().rollCatalog().orElseThrow();
                    var material = catalog.stream().map(ProductionPlanner.AvailableRoll::material)
                            .filter(row -> row.roll().materialKey().equals("matte-125-305")).findFirst().orElseThrow();
                    assertEquals(Optional.of(d("123")), material.lengthMetres());
                    var densities = catalog.stream().map(ProductionPlanner.AvailableRoll::material)
                            .collect(Collectors.toMap(row -> row.roll().materialKey(), row -> row.arealDensity().orElseThrow()));
                    var override = densities.get("matte-125-305");
                    assertEquals(d("140"), override.gramsPerSquareMetre());
                    assertEquals(CONFIRMED, override.status());
                    assertEquals("synthetic sample", override.source());
                    var other = densities.get("glossy-125-305");
                    assertEquals(0, d("150").compareTo(other.gramsPerSquareMetre()));
                    assertEquals(ESTIMATED, other.status());
                });
    }

    @Test
    void specialFilmCanBePlannedWithoutAFabricatedTariffAlias() {
        CONTEXT.withPropertyValues(PREFIX + "special-film-tariff-names.holographic=Синтетическое точное имя").run(context -> {
            var snapshot = context.getBean(CalculatorTechnologySource.class).snapshot();
            snapshot.specialWidths().forEach((film, widths) -> {
                if (film.specialMaterialKey().orElseThrow().equals("holographic")) return;
                var lamination = snapshot.laminationFor(film, PricingEngine.Mode.STANDARD, Optional.empty());
                assertEquals(widths, lamination.widths());
                var settings = snapshot.pricingSettings(PricingEngine.Mode.STANDARD, Optional.empty());
                var query = TariffLookup.Query.forPricing(TariffContext.Type.STANDARD,
                        new TariffLookup.PaperPosition("paper_prices:1"), Pricing.Chroma.COLOR_ONE_SIDE,
                        lamination, Set.of(), settings);
                var unavailable = assertInstanceOf(TariffLookup.Unavailable.class, query);
                var issue = unavailable.outcome().issues().get(0);
                assertEquals(CalculationIssue.Code.MISSING_SETTING, issue.code());
                assertEquals(Optional.of("lamination.tariffName"), issue.field());
                var result = calculate(snapshot, lamination, snapshot.defaultSheet(), Optional.empty());
                assertEquals(d("330"), rollPlan(result).roll().widthMm());
                assertTrue(result.commercial().isEmpty());
                assertThrows(IllegalArgumentException.class,
                        () -> snapshot.laminationFor(film, PricingEngine.Mode.PRO, Optional.of(d("305"))));
            });
        });
    }

    @Test
    void configuredSpecialAliasIsExactAndAppliesOnlyToTheNamedMaterial() {
        CONTEXT.withPropertyValues(PREFIX + "special-film-tariff-names.silk-feel=Синтетическое точное имя")
                .run(context -> {
                    var snapshot = context.getBean(CalculatorTechnologySource.class).snapshot();
                    assertEquals(1, snapshot.specialFilmTariffNames().size());
                    var film = snapshot.specialFilmTariffNames().keySet().iterator().next();
                    assertEquals(Optional.of("silk-feel"), film.specialMaterialKey());
                    var selection = snapshot.pricingSettings(PricingEngine.Mode.PRO, Optional.of(d("1")))
                            .resolveFilmTariff(film).orElseThrow();
                    assertEquals(new TariffContext.FilmSelection("Синтетическое точное имя", 28), selection);
                });
    }

    @ParameterizedTest
    @CsvSource({"32,,330", "75,,330", "125,,305", "250,,305",
            "32,330,330", "75,330.00,330", "32,305,305", "75,305.00,305",
            "125,305.00,305", "250,305,305", "125,330,305", "250,330.00,305"})
    void ordinaryWidthsAcceptsOnlyTheApprovedPhysicalOrCommercialChoice(int thickness, String requested,
                                                                         String physicalWidth) {
        var film = new OrderCalculator.Film(MATTE, thickness);
        var widths = film.ordinaryWidths(Optional.ofNullable(requested).map(CalculatorTechnologyConfigurationTest::d));
        assertEquals(new OrderCalculator.RollWidths(d("330"), d(physicalWidth)), widths);
    }

    @ParameterizedTest
    @ValueSource(strings = {"999", "0", "-1"})
    void ordinaryWidthsRejectsAnExplicitUnsupportedWidth(String requested) {
        var film = new OrderCalculator.Film(MATTE, 32);
        var width = Optional.of(d(requested));
        assertThrows(IllegalArgumentException.class, () -> film.ordinaryWidths(width));
        assertThrows(IllegalArgumentException.class, () -> new OrderCalculator.RollLamination(film, width, Optional.empty()));
        CONTEXT.run(context -> {
            var snapshot = context.getBean(CalculatorTechnologySource.class).snapshot();
            assertThrows(IllegalArgumentException.class, () -> snapshot.laminationFor(film, PricingEngine.Mode.PRO, width));
        });
    }

    @ParameterizedTest
    @CsvSource({"32,330", "75,330", "125,305", "250,305"})
    void ordinaryPolicyKeepsTheDefaultAndPermitsAnExplicitPhysical305MmRoll(int thickness, String defaultWidth) {
        CONTEXT.run(context -> {
            var snapshot = context.getBean(CalculatorTechnologySource.class).snapshot();
            var standard = calculate(snapshot, standardFilm(thickness), snapshot.defaultSheet(), Optional.empty());
            assertEquals(d(defaultWidth), rollPlan(standard).roll().widthMm());
            assertEquals(thickness >= 125, standard.commercial().isPresent());
            var film = new OrderCalculator.Film(MATTE, thickness);
            assertThrows(IllegalArgumentException.class,
                    () -> snapshot.laminationFor(film, PricingEngine.Mode.STANDARD, Optional.of(d("305"))));
            var manual = snapshot.laminationFor(film, PricingEngine.Mode.PRO, Optional.of(d("305.0")));
            var pro = calculate(snapshot, manual, snapshot.defaultSheet(), Optional.empty());
            assertEquals(d("305"), rollPlan(pro).roll().widthMm());
            assertTrue(pro.commercial().isEmpty());
            assertTrue(pro.rollWidthWarning().isEmpty());
        });
    }

    @Test
    void actualPlanUsesOnlyTheAuthorizedFeedAndMassUsesOneLayerDensity() {
        CONTEXT.run(context -> {
            var snapshot = context.getBean(CalculatorTechnologySource.class).snapshot();
            var lamination = standardFilm(125);
            var wideFirst = sheet("487", "324");
            var forced = calculate(snapshot, lamination, wideFirst, Optional.of(AS_GIVEN));
            var rolled = rollPlan(forced);
            assertEquals(ROTATED_90, rolled.feedOrientation());
            assertEquals(AS_GIVEN, assertInstanceOf(OrderCalculator.Planned.class, forced.production())
                    .plan().layout().productOrientation());

            var result = calculate(snapshot, lamination, snapshot.defaultSheet(), Optional.empty());
            assertEquals(AS_GIVEN, rollPlan(result).feedOrientation());
            var mass = assertInstanceOf(FinishedOrderMass.Calculated.class, result.mass());
            assertMass(mass.paper(), "81", CONFIRMED);
            assertMass(mass.laminate(), "74.25", ESTIMATED);
            assertMass(mass.total(), "155.25", ESTIMATED);
        });
    }

    private static OrderCalculator.Result calculate(CalculatorTechnologySnapshot snapshot,
                                                   OrderCalculator.RollLamination lamination, LayoutInput.SheetSize sheet,
                                                   Optional<LayoutInput.Orientation> productOrientation) {
        var zero = BigDecimal.ZERO;
        var edge = new LayoutInput.EdgesMm(zero, zero, zero, zero);
        var layout = new LayoutInput(sheet, new LayoutInput.ProductSize(d("50"), d("90")),
                new LayoutInput.Settings(edge, edge, edge, snapshot.businessCardCutIntervalMm(), Set.of(AS_GIVEN),
                        snapshot.productOrientations(productOrientation)));
        var paper = new Pricing.Paper("paper_prices:1", 300);
        var request = new OrderCalculator.Request(layout, 60, paper.tariffPositionKey(), Optional.of(paper.nominalDensity()),
                Pricing.Chroma.COLOR_ONE_SIDE, lamination, Map.of(), new OrderCalculator.UnavailableTariffs(List.of(MISSING_RATE)),
                Optional.empty(), Pricing.PriceBasis.PRODUCTION);
        var mode = productOrientation.isPresent() || lamination.requestedRollWidthMm().isPresent()
                ? PricingEngine.Mode.PRO : PricingEngine.Mode.STANDARD;
        return OrderCalculator.forContext(snapshot.technologyFor(sheet), snapshot.compatibilityProfile(),
                snapshot.pricingSettings(mode, Optional.empty())).calculate(request);
    }

    private static RollLaminationEngine.Plan rollPlan(OrderCalculator.Result result) {
        return assertInstanceOf(OrderCalculator.Planned.class, result.production()).plan().lamination().orElseThrow();
    }

    private static OrderCalculator.RollLamination standardFilm(int thickness) {
        return new OrderCalculator.RollLamination(new OrderCalculator.Film(MATTE, thickness),
                Optional.empty(), Optional.empty());
    }

    private static void assertMass(FinishedOrderMass.Measurement measurement, String grams,
                                   LaminateSpecification.DensityStatus status) {
        var value = assertInstanceOf(FinishedOrderMass.Available.class, measurement);
        assertEquals(0, d(grams).compareTo(value.grams()));
        assertEquals(status, value.densityStatus());
    }

    private static LayoutInput.SheetSize sheet(String width, String height) {
        return new LayoutInput.SheetSize(d(width), d(height));
    }

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }
}
