package com.zyumlik.springboot.alphaprintexpress.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record PaperFields(
        @NotBlank @Size(max = 255) String cell,
        @NotBlank @Size(max = 255) String name,
        @Positive int density,
        @Positive int width,
        @Positive int height,
        @Positive int officeId) {}
