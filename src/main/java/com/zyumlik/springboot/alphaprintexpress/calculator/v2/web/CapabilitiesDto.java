package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.Chroma;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.Mode;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.Operation;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.Orientation;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.PriceList;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.Surface;

import java.util.List;

public record CapabilitiesDto(
        List<ModeOption> modes,
        List<PriceList> priceLists,
        List<ChromaOption> chromaOptions,
        Defaults defaults,
        LongSheetPolicy longSheet,
        Lamination lamination,
        List<FinishingOption> finishingOperations) {
    public CapabilitiesDto {
        modes = List.copyOf(modes);
        priceLists = List.copyOf(priceLists);
        chromaOptions = List.copyOf(chromaOptions);
        finishingOperations = List.copyOf(finishingOperations);
    }

    public enum OverrideField {
        rollWidthMm, productOrientation, longSheetMultiplier, sheetMm, intervalMm
    }

    public enum SheetSelectionPolicy { PRIMARY_THEN_LONG_IF_DOES_NOT_FIT }
    public enum FeedPolicy { SHORT_EDGE_FIRST, LONG_EDGE_FIRST }
    public enum OverrideDefault { AUTOMATIC }
    public enum RollCatalogStatus { AVAILABLE, UNKNOWN, EMPTY, CONFLICTING }
    public enum TariffMappingStatus { CONFIGURED, NOT_CONFIGURED }
    public enum QuantityKind { BINARY, NON_NEGATIVE_INTEGER }

    public record ModeOption(Mode mode, List<OverrideField> manualOverrides) {
        public ModeOption {
            manualOverrides = List.copyOf(manualOverrides);
        }
    }
    public record ChromaOption(Chroma code, String label) {}
    public record Defaults(CalculationResponseDto.Dimensions sheetMm, CalculationResponseDto.Dimensions longSheetMm,
                           SheetSelectionPolicy sheetSelectionPolicy, String standardCutIntervalMm,
                           String businessCardCutIntervalMm, String nominalBleedMm, FeedPolicy laminationFeedPolicy,
                           List<Orientation> productOrientations, OverrideDefault overrides,
                           @JsonInclude(JsonInclude.Include.ALWAYS) Chroma chroma) {
        public Defaults {
            productOrientations = List.copyOf(productOrientations);
        }
    }
    public record LongSheetPolicy(String thresholdMm, int smallRunMaximumSheets, String smallRunMultiplier,
                                  String largeRunMultiplier) {}
    public record Lamination(RollCatalogStatus catalogStatus, int sides, List<OrdinaryFilm> ordinary,
                             List<SpecialFilm> special) {
        public Lamination {
            ordinary = List.copyOf(ordinary);
            special = List.copyOf(special);
        }
    }
    public record OrdinaryFilm(Surface surface, int thicknessMicrons, List<String> physicalWidthsMm,
                               String standardBasisWidthMm, String standardProductionWidthMm,
                               boolean standardProductionWidthAvailable, String proConditionalWidthMm) {
        public OrdinaryFilm {
            physicalWidthsMm = List.copyOf(physicalWidthsMm);
        }
    }
    public record SpecialFilm(String materialKey, String name, int thicknessMicrons, String physicalWidthMm,
                              TariffMappingStatus tariffMappingStatus) {}
    public record FinishingOption(Operation operation, String label, QuantityKind quantityKind, String unit) {}
}
