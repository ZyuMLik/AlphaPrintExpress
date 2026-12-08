package com.zyumlik.springboot.alphaprintexpress.calculator.v2.config;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorAccessPolicy;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorTechnologySnapshot;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorTechnologySource;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CompatibilityProfile;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.OrderCalculator;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.ProductionPlanner;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.RollLaminationEngine;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Fallback;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.Surface.GLOSSY;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.Surface.MATTE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.Surface.UNSPECIFIED;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CalculatorTechnologyProperties.class)
public class CalculatorTechnologyConfiguration {
    private static final BigDecimal SPECIAL_WIDTH_MM = BigDecimal.valueOf(330);
    private static final List<SpecialFilm> SPECIAL_FILMS = List.of(
            new SpecialFilm("silk-feel", "Silk Feel", 28),
            new SpecialFilm("silk-feel-ultra-bond", "Silk Feel Ultra Bond", 42),
            new SpecialFilm("holographic", "Голографическая", 28));

    @Bean
    @Fallback
    CalculatorTechnologySource configuredCalculatorTechnology(CalculatorTechnologyProperties properties) {
        var snapshot = snapshot(properties);
        return () -> snapshot;
    }

    @Bean
    @Fallback
    CalculatorAccessPolicy publicCalculatorAccessPolicy() {
        return (principal, action) -> true;
    }

    private static CalculatorTechnologySnapshot snapshot(CalculatorTechnologyProperties properties) {
        var catalog = new ArrayList<ProductionPlanner.AvailableRoll>();
        for (var surface : List.of(MATTE, GLOSSY)) {
            for (int thickness : OrderCalculator.Film.ordinaryThicknessesMicrons()) {
                var film = new OrderCalculator.Film(surface, thickness);
                var widths = film.ordinaryProductionWidthsMm();
                for (int priority = 0; priority < widths.size(); priority++) {
                    var width = widths.get(priority);
                    var family = surface.name().toLowerCase(Locale.ROOT);
                    var key = family + "-" + thickness + "-" + width.toPlainString();
                    catalog.add(material(properties, key, key, film, width, priority));
                }
            }
        }

        Map<OrderCalculator.Film, OrderCalculator.RollWidths> specialWidths = new LinkedHashMap<>();
        Map<OrderCalculator.Film, String> tariffNames = new LinkedHashMap<>();
        Map<OrderCalculator.Film, String> displayNames = new LinkedHashMap<>();
        var specialPolicy = new OrderCalculator.RollWidths(SPECIAL_WIDTH_MM, SPECIAL_WIDTH_MM);
        for (var special : SPECIAL_FILMS) {
            var film = new OrderCalculator.Film(UNSPECIFIED, special.thickness(), Optional.of(special.key()));
            specialWidths.put(film, specialPolicy);
            displayNames.put(film, special.name());
            catalog.add(material(properties, special.key(), special.name(), film, SPECIAL_WIDTH_MM, 0));
            var tariffName = properties.specialFilmTariffNames().get(special.key());
            if (tariffName != null) {
                tariffNames.put(film, tariffName);
            }
        }

        var materialKeys = catalog.stream().map(row -> row.material().roll().materialKey()).toList();
        if (!materialKeys.containsAll(properties.materialDetails().keySet())) {
            throw new IllegalArgumentException("Material details contain an unknown catalog key");
        }
        if (tariffNames.size() != properties.specialFilmTariffNames().size()) {
            throw new IllegalArgumentException("A special tariff mapping contains an unknown material key");
        }
        Optional<List<ProductionPlanner.AvailableRoll>> selectedCatalog = switch (properties.catalogState()) {
            case APPROVED -> Optional.of(List.copyOf(catalog));
            case UNKNOWN -> Optional.empty();
            case EMPTY -> Optional.of(List.of());
        };

        return new CalculatorTechnologySnapshot(CompatibilityProfile.CALCULATOR_1_0,
                new LayoutInput.SheetSize(properties.defaultSheetWidthMm(), properties.defaultSheetHeightMm()),
                new LayoutInput.SheetSize(properties.longSheetWidthMm(), properties.longSheetHeightMm()),
                properties.standardCutIntervalMm(), properties.businessCardCutIntervalMm(), properties.nominalBleedMm(),
                properties.feedPolicy(), selectedCatalog, specialWidths, PricingEngine.LongSheetProfile.DEFAULT,
                tariffNames, displayNames, properties.sra3MaterialNames());
    }

    private static ProductionPlanner.AvailableRoll material(CalculatorTechnologyProperties properties, String key,
                                                              String name, OrderCalculator.Film film, BigDecimal width,
                                                              int priority) {
        var details = Optional.ofNullable(properties.materialDetails().get(key));
        var density = details.filter(value -> value.arealDensityGsm() != null)
                .map(value -> new LaminateSpecification.ArealDensity(value.arealDensityGsm(),
                        value.densitySource(), value.densityStatus()))
                .orElseGet(() -> new LaminateSpecification.ArealDensity(
                        properties.filmDensityGramsPerCubicCentimetre().multiply(BigDecimal.valueOf(film.thicknessMicrons())),
                        "Configured volumetric density × thickness", LaminateSpecification.DensityStatus.ESTIMATED));
        var roll = new RollLaminationEngine.Roll(key, width, film.thicknessMicrons());
        var specification = new LaminateSpecification(roll, details.map(CalculatorTechnologyProperties.MaterialDetails::manufacturer),
                details.map(CalculatorTechnologyProperties.MaterialDetails::supplier),
                details.map(CalculatorTechnologyProperties.MaterialDetails::nameOrArticle).orElse(name),
                details.map(CalculatorTechnologyProperties.MaterialDetails::lengthMetres), film.surface(), Optional.of(density));
        return new ProductionPlanner.AvailableRoll(specification, priority);
    }

    private record SpecialFilm(String key, String name, int thickness) {}
}
