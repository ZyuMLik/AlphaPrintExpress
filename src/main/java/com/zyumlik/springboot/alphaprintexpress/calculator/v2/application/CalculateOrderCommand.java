package com.zyumlik.springboot.alphaprintexpress.calculator.v2.application;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Customer selections only. Values are validated by the application before reading a price list. */
public record CalculateOrderCommand(
        Optional<Dimensions> sheet,
        Dimensions product,
        BigDecimal quantity,
        Optional<BigDecimal> intervalMm,
        PaperSelection paper,
        Pricing.Chroma chroma,
        Lamination lamination,
        Map<Pricing.Operation, BigDecimal> operationsPerProduct,
        TariffContext.Type priceList,
        PricingEngine.Mode mode,
        Pricing.PriceBasis priceBasis,
        Optional<BigDecimal> rollWidthMm,
        Optional<LayoutInput.Orientation> productOrientation,
        Optional<BigDecimal> longSheetMultiplier) {

    public CalculateOrderCommand {
        // Preserve invalid values for field-level validation, while isolating the command from caller mutation.
        if (operationsPerProduct != null) {
            operationsPerProduct = Collections.unmodifiableMap(new LinkedHashMap<>(operationsPerProduct));
        }
    }

    public record Dimensions(BigDecimal widthMm, BigDecimal heightMm) {}

    /** Expected attributes only verify that the selected tariff row is still current. */
    public record PaperSelection(String key, Optional<String> expectedName, Optional<BigDecimal> expectedDensityGsm) {}

    public sealed interface Lamination permits NoLamination, OrdinaryFilm, SpecialFilm {}

    public record NoLamination() implements Lamination {}

    public record OrdinaryFilm(LaminateSpecification.Surface surface, BigDecimal thicknessMicrons) implements Lamination {}

    public record SpecialFilm(String materialKey, BigDecimal thicknessMicrons) implements Lamination {}
}
