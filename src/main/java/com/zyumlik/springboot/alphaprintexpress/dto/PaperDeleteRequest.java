package com.zyumlik.springboot.alphaprintexpress.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** Version and office snapshot required by the protected delete operation. */
public record PaperDeleteRequest(
        @JsonDeserialize(using = PaperUpdateRequest.TextValue.class) String expectedVersion,
        @NotNull @Positive @JsonDeserialize(using = PaperUpdateRequest.IntegerValue.class) Integer expectedOfficeId) {}
