package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculateOrderCommand;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

public final class CalculationRequestMapper {
    static final int MAX_NUMERIC_LENGTH = 160;
    private static final int MAX_DECIMAL_COMPONENT = 64;
    private static final int MAX_EXPONENT = MAX_NUMERIC_LENGTH + MAX_DECIMAL_COMPONENT;
    private static final Pattern DECIMAL = Pattern.compile("-?(0|[1-9][0-9]*)(?:\\.([0-9]+))?(?:[eE]([+-]?)(0|[1-9][0-9]*))?");

    public CalculateOrderCommand map(CalculationRequestDto request) {
        var paper = request.paper();
        var overrides = request.overrides();
        return new CalculateOrderCommand(
                Optional.ofNullable(request.sheetMm()).map(value -> dimensions(value, "sheetMm")),
                dimensions(request.productMm(), "productMm"), BigDecimal.valueOf(request.quantity()),
                Optional.ofNullable(request.intervalMm()).map(value -> decimal(value, "intervalMm")),
                new CalculateOrderCommand.PaperSelection(paper.positionKey(), Optional.ofNullable(paper.expectedName()),
                        Optional.ofNullable(paper.expectedDensityGsm()).map(BigDecimal::valueOf)),
                Pricing.Chroma.valueOf(request.chroma().name()), lamination(request.lamination()),
                operations(request.operations()),
                TariffContext.Type.valueOf(request.priceList().name()), PricingEngine.Mode.valueOf(request.mode().name()),
                Pricing.PriceBasis.valueOf(request.priceBasis().name()),
                Optional.ofNullable(overrides).map(CalculationRequestDto.Overrides::rollWidthMm)
                        .map(value -> decimal(value, "overrides.rollWidthMm")),
                Optional.ofNullable(overrides).map(CalculationRequestDto.Overrides::productOrientation)
                        .map(value -> LayoutInput.Orientation.valueOf(value.name())),
                Optional.ofNullable(overrides).map(CalculationRequestDto.Overrides::longSheetMultiplier)
                        .map(value -> decimal(value, "overrides.longSheetMultiplier")));
    }

    private static CalculateOrderCommand.Dimensions dimensions(CalculationRequestDto.Dimensions dimensions, String field) {
        return new CalculateOrderCommand.Dimensions(decimal(dimensions.width(), field + ".width"),
                decimal(dimensions.height(), field + ".height"));
    }

    private static CalculateOrderCommand.Lamination lamination(CalculationRequestDto.Lamination lamination) {
        if (lamination instanceof CalculationRequestDto.OrdinaryFilm ordinary) {
            return new CalculateOrderCommand.OrdinaryFilm(LaminateSpecification.Surface.valueOf(ordinary.surface().name()),
                    BigDecimal.valueOf(ordinary.thicknessMicrons()));
        }
        if (lamination instanceof CalculationRequestDto.SpecialFilm special) {
            return new CalculateOrderCommand.SpecialFilm(special.materialKey(), BigDecimal.valueOf(special.thicknessMicrons()));
        }
        if (lamination instanceof CalculationRequestDto.NoLamination) {
            return new CalculateOrderCommand.NoLamination();
        }
        throw CalculationRequestException.invalid("lamination", "Обязательное поле отсутствует.");
    }

    private static Map<Pricing.Operation, BigDecimal> operations(Map<CalculationRequestDto.Operation, Integer> operations) {
        var counts = new EnumMap<Pricing.Operation, BigDecimal>(Pricing.Operation.class);
        operations.forEach((operation, count) -> {
            var coreOperation = Pricing.Operation.valueOf(operation.name());
            boolean fixed = coreOperation.fixedPerProduct();
            if (count < 0 || (fixed && count > 1)) {
                throw CalculationRequestException.invalid("operations." + operation.name(),
                        fixed ? "Количество операции должно быть 0 или 1." : "Количество операции должно быть неотрицательным.");
            }
            counts.put(coreOperation, BigDecimal.valueOf(count));
        });
        return counts;
    }

    private static BigDecimal decimal(String lexeme, String field) {
        if (lexeme == null) {
            throw CalculationRequestException.invalid(field, "Ожидается десятичная строка.");
        }
        if (lexeme.length() > MAX_NUMERIC_LENGTH) {
            throw CalculationRequestException.limit(field, MAX_NUMERIC_LENGTH);
        }
        var matcher = DECIMAL.matcher(lexeme);
        if (!matcher.matches()) {
            throw CalculationRequestException.invalid(field, "Ожидается десятичная строка с точкой.");
        }
        String fraction = matcher.group(2) == null ? "" : matcher.group(2);
        String digits = matcher.group(1) + fraction;
        int firstNonZero = 0;
        while (firstNonZero < digits.length() && digits.charAt(firstNonZero) == '0') {
            firstNonZero++;
        }
        int precision = Math.max(1, digits.length() - firstNonZero);
        int exponent = boundedExponent(matcher.group(4), field);
        if ("-".equals(matcher.group(3))) {
            exponent = -exponent;
        }
        int scale = fraction.length() - exponent;
        if (precision > MAX_DECIMAL_COMPONENT || Math.abs(scale) > MAX_DECIMAL_COMPONENT
                || Math.abs(precision - 1 - scale) > MAX_DECIMAL_COMPONENT) {
            throw CalculationRequestException.limit(field, MAX_DECIMAL_COMPONENT);
        }
        return new BigDecimal(lexeme);
    }

    private static int boundedExponent(String digits, String field) {
        if (digits == null) {
            return 0;
        }
        int exponent = 0;
        for (int index = 0; index < digits.length(); index++) {
            exponent = exponent * 10 + digits.charAt(index) - '0';
            if (exponent > MAX_EXPONENT) {
                throw CalculationRequestException.limit(field, MAX_DECIMAL_COMPONENT);
            }
        }
        return exponent;
    }
}
