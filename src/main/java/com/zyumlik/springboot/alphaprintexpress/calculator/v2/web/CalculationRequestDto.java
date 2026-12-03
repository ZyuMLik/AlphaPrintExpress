package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Map;

/**
 * External selections decoded by CalculationRequestReader. Decimal strings retain their original lexemes.
 * Absent sheet and interval fields select automatic defaults.
 */
public record CalculationRequestDto(
        Dimensions sheetMm,
        Dimensions productMm,
        int quantity,
        String intervalMm,
        Paper paper,
        Chroma chroma,
        Lamination lamination,
        Map<Operation, Integer> operations,
        PriceList priceList,
        Mode mode,
        PriceBasis priceBasis,
        Overrides overrides) {
    public CalculationRequestDto {
        operations = Map.copyOf(operations);
    }

    public record Dimensions(String width, String height) {}
    public record Paper(String positionKey, String expectedName, Integer expectedDensityGsm) {}
    public record Overrides(String rollWidthMm, Orientation productOrientation, String longSheetMultiplier) {}

    public sealed interface Lamination permits NoLamination, OrdinaryFilm, SpecialFilm {}
    public record NoLamination() implements Lamination {}
    public record OrdinaryFilm(Surface surface, int thicknessMicrons) implements Lamination {}
    public record SpecialFilm(String materialKey, int thicknessMicrons) implements Lamination {}

    public enum Chroma {
        COLOR_ONE_SIDE("4+0"), COLOR_BOTH_SIDES("4+4"), COLOR_AND_MONO("4+1"),
        MONO_ONE_SIDE("1+0"), MONO_BOTH_SIDES("1+1"), NO_PRINTING("0+0");

        private final String wireValue;

        Chroma(String wireValue) {
            this.wireValue = wireValue;
        }

        @JsonValue
        public String wireValue() {
            return wireValue;
        }

        static Chroma fromWire(String value) {
            for (var chroma : values()) {
                if (chroma.wireValue.equals(value)) {
                    return chroma;
                }
            }
            throw CalculationRequestException.invalid("chroma", "Неизвестная цветность.");
        }
    }

    public enum LaminationKind { NONE, ORDINARY, SPECIAL }
    public enum Surface { MATTE, GLOSSY }
    public enum Operation { CUTTING, ROUND_CORNERS, BADGE_HOLE, CREASING, FOLDING, PERFORATION, DRILLING }
    public enum Mode { STANDARD, PRO }
    public enum PriceList { STANDARD, AGENCY }
    public enum PriceBasis { PRODUCTION, COMMERCIAL }
    public enum Orientation { AS_GIVEN, ROTATED_90 }
}
