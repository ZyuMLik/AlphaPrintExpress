package com.zyumlik.springboot.alphaprintexpress.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.regex.Pattern;

@JsonIgnoreProperties("dateOfChanges")
public record PaperUpdateRequest(
        @NotNull @Positive @JsonDeserialize(using = IntegerValue.class) Integer id,
        @NotBlank @Size(max = 255) @JsonDeserialize(using = TextValue.class) String cell,
        @NotBlank @Size(max = 255) @JsonDeserialize(using = TextValue.class) String name,
        @NotNull @Positive @JsonDeserialize(using = IntegerValue.class) Integer density,
        @NotNull @Positive @JsonDeserialize(using = IntegerValue.class) Integer width,
        @NotNull @Positive @JsonDeserialize(using = IntegerValue.class) Integer height,
        @NotNull @JsonDeserialize(using = DeltaValue.class) Integer sheets,
        @NotNull @Valid OfficeId officePaper) {

    public PaperFields fields() {
        return new PaperFields(cell, name, density, width, height, officePaper.id());
    }

    @JsonIgnoreProperties("office")
    public record OfficeId(@NotNull @Positive @JsonDeserialize(using = IntegerValue.class) Integer id) {}

    public static class IntegerValue extends JsonDeserializer<Integer> {
        private static final Pattern DECIMAL = Pattern.compile("[+-]?[0-9]+");

        @Override
        public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                return parser.getIntValue();
            }
            if (parser.hasToken(JsonToken.VALUE_STRING)) {
                String text = parser.getText();
                if (text.isEmpty() && permitsEmpty()) {
                    return 0;
                }
                if (DECIMAL.matcher(text).matches()) {
                    try {
                        return Integer.valueOf(text);
                    } catch (NumberFormatException ex) {
                        return context.reportInputMismatch(Integer.class, "Integer is outside the supported range");
                    }
                }
            }
            return context.reportInputMismatch(Integer.class, "Expected a decimal integer");
        }

        protected boolean permitsEmpty() {
            return false;
        }
    }

    public static final class DeltaValue extends IntegerValue {
        @Override
        protected boolean permitsEmpty() {
            return true;
        }
    }

    public static final class TextValue extends JsonDeserializer<String> {
        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (parser.hasToken(JsonToken.VALUE_STRING)) {
                return parser.getText();
            }
            return context.reportInputMismatch(String.class, "Expected a string");
        }
    }
}
