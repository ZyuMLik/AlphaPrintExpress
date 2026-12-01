package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/** Reference data supplied by the technology catalog for a roll material. */
public record LaminateSpecification(
        RollLaminationEngine.Roll roll,
        Optional<String> manufacturer,
        Optional<String> supplier,
        String nameOrArticle,
        BigDecimal lengthMetres,
        Surface surface,
        Optional<ArealDensity> arealDensity) {
    public LaminateSpecification {
        Objects.requireNonNull(roll, "roll");
        Objects.requireNonNull(manufacturer, "manufacturer");
        Objects.requireNonNull(supplier, "supplier");
        Objects.requireNonNull(nameOrArticle, "nameOrArticle");
        Objects.requireNonNull(lengthMetres, "lengthMetres");
        Objects.requireNonNull(surface, "surface");
        Objects.requireNonNull(arealDensity, "arealDensity");
        if (roll.materialKey().isBlank() || nameOrArticle.isBlank()) {
            throw new IllegalArgumentException("Material key and name or article must be present");
        }
        if (roll.thicknessMicrons() <= 0 || roll.widthMm().signum() <= 0 || lengthMetres.signum() <= 0) {
            throw new IllegalArgumentException("Roll dimensions and thickness must be positive");
        }
    }

    boolean matches(RollLaminationEngine.Roll candidate, Surface candidateSurface) {
        return surface == candidateSurface && roll.materialKey().equals(candidate.materialKey())
                && roll.widthMm().compareTo(candidate.widthMm()) == 0
                && roll.thicknessMicrons() == candidate.thicknessMicrons();
    }

    boolean sameCharacteristics(LaminateSpecification other) {
        return matches(other.roll, other.surface) && manufacturer.equals(other.manufacturer)
                && supplier.equals(other.supplier) && nameOrArticle.equals(other.nameOrArticle)
                && lengthMetres.compareTo(other.lengthMetres) == 0
                && arealDensity.map(density -> other.arealDensity.filter(density::sameCharacteristics).isPresent())
                        .orElseGet(other.arealDensity::isEmpty);
    }

    public enum Surface {
        MATTE, GLOSSY;

        public static Surface fromBoxLabel(String label) {
            return Objects.requireNonNull(label, "label").toUpperCase(Locale.ROOT).contains("MATT") ? MATTE : GLOSSY;
        }
    }

    public enum DensityStatus {
        CONFIRMED, ESTIMATED
    }

    public record ArealDensity(BigDecimal gramsPerSquareMetre, String source, DensityStatus status) {
        public ArealDensity {
            Objects.requireNonNull(gramsPerSquareMetre, "gramsPerSquareMetre");
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(status, "status");
            if (source.isBlank()) {
                throw new IllegalArgumentException("Areal density source must be present");
            }
        }

        private boolean sameCharacteristics(ArealDensity other) {
            return gramsPerSquareMetre.compareTo(other.gramsPerSquareMetre) == 0 && source.equals(other.source)
                    && status == other.status;
        }
    }
}
