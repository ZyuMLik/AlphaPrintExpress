package com.zyumlik.springboot.alphaprintexpress.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record PaperEditorRequest(
        @JsonDeserialize(using = PaperUpdateRequest.TextValue.class) String expectedVersion,
        @NotNull @JsonDeserialize(using = PaperUpdateRequest.IntegerValue.class) Integer delta,
        @Positive @JsonDeserialize(using = PaperUpdateRequest.IntegerValue.class) Integer expectedOfficeId,
        @Valid PaperFields metadata) {}
