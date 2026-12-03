package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

public record PaperPositionsDto(List<Material> materials) {
    public PaperPositionsDto {
        materials = List.copyOf(materials);
    }

    public record Material(String name, List<Density> densities) {
        public Material {
            densities = List.copyOf(densities);
        }
    }

    public record Density(int densityGsm, boolean ambiguous, boolean requiresPriceListReview, List<Position> positions) {
        public Density {
            positions = List.copyOf(positions);
        }
    }

    public record Position(String positionKey,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String historicalFormatLabel) {}
}
