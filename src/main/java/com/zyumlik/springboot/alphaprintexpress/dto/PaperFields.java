package com.zyumlik.springboot.alphaprintexpress.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record PaperFields(
        @NotBlank @Size(max = 255) @JsonDeserialize(using = PaperUpdateRequest.TextValue.class) String cell,
        @NotBlank @Size(max = 255) @JsonDeserialize(using = PaperUpdateRequest.TextValue.class) String name,
        @Positive @JsonDeserialize(using = PaperUpdateRequest.IntegerValue.class) int density,
        @Positive @JsonDeserialize(using = PaperUpdateRequest.IntegerValue.class) int width,
        @Positive @JsonDeserialize(using = PaperUpdateRequest.IntegerValue.class) int height,
        @Positive @JsonDeserialize(using = PaperUpdateRequest.IntegerValue.class) int officeId) {}
