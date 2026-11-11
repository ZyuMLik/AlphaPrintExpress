package com.zyumlik.springboot.alphaprintexpress.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record PaperSaveForm(
        @PositiveOrZero Integer id,
        @NotBlank @Size(max = 255) String cell,
        @NotBlank @Size(max = 255) String name,
        @NotNull @Positive Integer density,
        @NotNull @Positive Integer width,
        @NotNull @Positive Integer height,
        @NotNull @Positive Integer officeid,
        Integer sheets,
        @NotNull Integer addSheets) {

    public static PaperSaveForm defaults(int officeId) {
        return new PaperSaveForm(0, null, null, 300, 324, 487, officeId, 1, 0);
    }

    public boolean editing() {
        return id != null && id > 0;
    }

    public PaperFields fields() {
        return new PaperFields(cell, name, density, width, height, officeid);
    }
}
