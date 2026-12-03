package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.core.exc.StreamConstraintsException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestMapper.MAX_NUMERIC_LENGTH;

public final class CalculationRequestReader {
    private static final int MAX_BODY_BYTES = 16 * 1024;
    private static final int MAX_DEPTH = 8;
    private static final int MAX_TOKENS = 256;
    private static final int MAX_NAME_LENGTH = 64;
    private static final int MAX_STRING_LENGTH = 256;
    private static final JsonFactory JSON = JsonFactory.builder()
            .disable(JsonFactory.Feature.INTERN_FIELD_NAMES)
            .disable(JsonFactory.Feature.CANONICALIZE_FIELD_NAMES)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(MAX_DEPTH).maxTokenCount(MAX_TOKENS)
                    .maxNameLength(MAX_NAME_LENGTH).maxStringLength(MAX_STRING_LENGTH)
                    .maxNumberLength(MAX_NUMERIC_LENGTH).build())
            .build();

    private static final String OWS = "[ \t]*";
    private static final String TOKEN = "[!#$%&'*+.^_\u0060|~0-9A-Za-z-]++";
    private static final String QUOTED = "\"(?:[\t !\\x23-\\x5B\\x5D-\\x7E]|\\\\[\t -~])*+\"";
    private static final Pattern JSON_TYPE = Pattern.compile(OWS + "application/json" + OWS, Pattern.CASE_INSENSITIVE);
    private static final Pattern PARAMETER = Pattern.compile(";" + OWS + "(" + TOKEN + ")" + OWS + "=" + OWS
            + "(" + TOKEN + "|" + QUOTED + ")" + OWS);
    private static final Pattern IDENTITY = Pattern.compile(OWS + "identity" + OWS, Pattern.CASE_INSENSITIVE);

    /** A negative declared length means unknown. The caller owns the supplied stream. */
    public CalculationRequestDto read(InputStream body, long declaredLength, String contentType, String contentEncoding)
            throws IOException {
        if (declaredLength > MAX_BODY_BYTES) {
            throw bodyTooLarge();
        }
        checkHeaders(contentType, contentEncoding);
        byte[] bytes = body.readNBytes(MAX_BODY_BYTES + 1);
        if (bytes.length > MAX_BODY_BYTES) {
            throw bodyTooLarge();
        }
        var utf8 = new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8.newDecoder());
        try (JsonParser parser = JSON.createParser(utf8)) {
            JsonToken first = parser.nextToken();
            if (first == null) {
                throw problem(ApiProblemDto.Code.INVALID_JSON, "body", "Тело запроса не содержит JSON.");
            }
            if (first != JsonToken.START_OBJECT) {
                throw CalculationRequestException.invalid("body", "Ожидается объект JSON.");
            }
            var fields = readObject(parser);
            if (parser.nextToken() != null) {
                throw problem(ApiProblemDto.Code.INVALID_JSON, "body", "Ожидается одно корневое значение JSON.");
            }
            return request(new Fields(fields, ""));
        } catch (StreamConstraintsException exceeded) {
            throw problem(ApiProblemDto.Code.JSON_LIMIT_EXCEEDED, "body", "Превышено техническое ограничение JSON.");
        } catch (IOException malformedJson) {
            // The input stream was read above. Here IOException only describes parsing or UTF-8 decoding.
            throw problem(ApiProblemDto.Code.INVALID_JSON, "body", "Некорректный JSON или кодировка UTF-8.");
        }
    }

    private static Map<String, Object> readObject(JsonParser parser) throws IOException {
        Map<String, Object> fields = new HashMap<>();
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            if (parser.currentToken() != JsonToken.FIELD_NAME) {
                throw problem(ApiProblemDto.Code.INVALID_JSON, "body", "Некорректная структура объекта JSON.");
            }
            String name = parser.currentName();
            if (name.length() > MAX_NAME_LENGTH) {
                throw CalculationRequestException.limit("body", MAX_NAME_LENGTH);
            }
            JsonToken token = parser.nextToken();
            if (token == null) {
                throw problem(ApiProblemDto.Code.INVALID_JSON, "body", "Отсутствует значение поля JSON.");
            }
            Object value = switch (token) {
                case START_OBJECT -> readObject(parser);
                case VALUE_STRING -> text(parser, MAX_STRING_LENGTH);
                case VALUE_NUMBER_INT -> new IntegerToken(text(parser, MAX_NUMERIC_LENGTH));
                case VALUE_NUMBER_FLOAT -> {
                    text(parser, MAX_NUMERIC_LENGTH);
                    yield JsonToken.VALUE_NUMBER_FLOAT;
                }
                // Arrays and other scalar types have no place in this schema.
                case START_ARRAY -> throw CalculationRequestException.invalid("body", "Массивы в запросе не допускаются.");
                default -> token;
            };
            fields.put(name, value);
        }
        return fields;
    }

    private static String text(JsonParser parser, int limit) throws IOException {
        String text = parser.getText();
        if (text.length() > limit) {
            throw CalculationRequestException.limit("body", limit);
        }
        return text;
    }

    private static CalculationRequestDto request(Fields root) {
        root.only("sheetMm", "productMm", "quantity", "intervalMm", "paper", "chroma", "lamination",
                "operations", "priceList", "mode", "priceBasis", "overrides");
        var paper = root.object("paper");
        paper.only("positionKey", "expectedName", "expectedDensityGsm");
        var overrides = root.has("overrides") ? overrides(root.object("overrides")) : null;
        var sheet = root.has("sheetMm") ? dimensions(root.object("sheetMm")) : null;
        return new CalculationRequestDto(sheet, dimensions(root.object("productMm")),
                root.integer("quantity"), root.optionalString("intervalMm"),
                new CalculationRequestDto.Paper(paper.string("positionKey"), paper.optionalString("expectedName"),
                        paper.has("expectedDensityGsm") ? paper.integer("expectedDensityGsm") : null),
                CalculationRequestDto.Chroma.fromWire(root.string("chroma")), lamination(root.object("lamination")),
                operations(root.object("operations")), root.enumValue("priceList", CalculationRequestDto.PriceList.class),
                root.enumValue("mode", CalculationRequestDto.Mode.class),
                root.enumValue("priceBasis", CalculationRequestDto.PriceBasis.class), overrides);
    }

    private static CalculationRequestDto.Dimensions dimensions(Fields fields) {
        fields.only("width", "height");
        return new CalculationRequestDto.Dimensions(fields.string("width"), fields.string("height"));
    }

    private static CalculationRequestDto.Overrides overrides(Fields fields) {
        fields.only("rollWidthMm", "productOrientation", "longSheetMultiplier");
        var orientation = fields.has("productOrientation")
                ? fields.enumValue("productOrientation", CalculationRequestDto.Orientation.class) : null;
        return new CalculationRequestDto.Overrides(fields.optionalString("rollWidthMm"), orientation,
                fields.optionalString("longSheetMultiplier"));
    }

    private static CalculationRequestDto.Lamination lamination(Fields fields) {
        return switch (fields.enumValue("kind", CalculationRequestDto.LaminationKind.class)) {
            case NONE -> {
                fields.only("kind");
                yield new CalculationRequestDto.NoLamination();
            }
            case ORDINARY -> {
                fields.only("kind", "surface", "thicknessMicrons");
                yield new CalculationRequestDto.OrdinaryFilm(
                        fields.enumValue("surface", CalculationRequestDto.Surface.class), fields.integer("thicknessMicrons"));
            }
            case SPECIAL -> {
                fields.only("kind", "materialKey", "thicknessMicrons");
                yield new CalculationRequestDto.SpecialFilm(fields.string("materialKey"), fields.integer("thicknessMicrons"));
            }
        };
    }

    private static Map<CalculationRequestDto.Operation, Integer> operations(Fields fields) {
        Map<CalculationRequestDto.Operation, Integer> counts = new EnumMap<>(CalculationRequestDto.Operation.class);
        for (String key : fields.values().keySet()) {
            var operation = enumValue(key, fields.path(), CalculationRequestDto.Operation.class);
            counts.put(operation, fields.integer(key));
        }
        return counts;
    }

    private static <E extends Enum<E>> E enumValue(String value, String field, Class<E> type) {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException unknown) {
            throw CalculationRequestException.invalid(field, "Неизвестное значение перечисления.");
        }
    }

    private static void checkHeaders(String contentType, String contentEncoding) {
        if (contentEncoding != null && !IDENTITY.matcher(contentEncoding).matches()) {
            throw problem(ApiProblemDto.Code.UNSUPPORTED_CONTENT_ENCODING, "Content-Encoding",
                    "Поддерживается только тело без сжатия.");
        }
        if (contentType == null || !isJsonUtf8(contentType)) {
            throw problem(ApiProblemDto.Code.UNSUPPORTED_MEDIA_TYPE, "Content-Type",
                    "Требуется application/json в кодировке UTF-8.");
        }
    }

    private static boolean isJsonUtf8(String value) {
        var mediaType = JSON_TYPE.matcher(value);
        if (!mediaType.lookingAt()) {
            return false;
        }
        var parameter = PARAMETER.matcher(value);
        Set<String> names = new HashSet<>();
        for (int offset = mediaType.end(); offset < value.length(); offset = parameter.end()) {
            if (!parameter.region(offset, value.length()).lookingAt()) {
                return false;
            }
            var name = parameter.group(1).toLowerCase(Locale.ROOT);
            if (!names.add(name) || (name.equals("charset") && !isUtf8(parameter.group(2)))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isUtf8(String value) {
        if (value.startsWith("\"")) {
            value = value.substring(1, value.length() - 1).replaceAll("\\\\(.)", "$1");
        }
        try {
            return StandardCharsets.UTF_8.equals(Charset.forName(value));
        } catch (IllegalArgumentException invalidCharset) {
            return false;
        }
    }

    private static CalculationRequestException bodyTooLarge() {
        return new CalculationRequestException(ApiProblemDto.Code.PAYLOAD_TOO_LARGE, "body",
                Map.of(DiagnosticDto.Parameter.LIMIT, Integer.toString(MAX_BODY_BYTES)),
                "Размер тела запроса превышает 16 КиБ.");
    }

    private static CalculationRequestException problem(ApiProblemDto.Code code, String field, String message) {
        return new CalculationRequestException(code, field, Map.of(), message);
    }

    private record IntegerToken(String lexeme) {}

    private record Fields(Map<String, Object> values, String path) {
        void only(String... allowed) {
            if (!Set.of(allowed).containsAll(values.keySet())) {
                throw CalculationRequestException.invalid(path.isEmpty() ? "body" : path,
                        "Объект содержит неизвестное или неприменимое поле.");
            }
        }

        boolean has(String field) {
            return values.containsKey(field);
        }

        String optionalString(String field) {
            return has(field) ? string(field) : null;
        }

        String string(String field) {
            Object value = required(field);
            if (value instanceof String text) {
                return text;
            }
            throw CalculationRequestException.invalid(child(field), "Ожидается строка JSON.");
        }

        int integer(String field) {
            Object value = required(field);
            if (value instanceof IntegerToken number) {
                try {
                    return Integer.parseInt(number.lexeme());
                } catch (NumberFormatException outOfRange) {
                    throw CalculationRequestException.invalid(child(field), "Целое число вне диапазона int.");
                }
            }
            throw CalculationRequestException.invalid(child(field), "Ожидается целое число JSON.");
        }

        <E extends Enum<E>> E enumValue(String field, Class<E> type) {
            return CalculationRequestReader.enumValue(string(field), child(field), type);
        }

        @SuppressWarnings("unchecked")
        Fields object(String field) {
            Object value = required(field);
            if (value instanceof Map<?, ?> map) {
                // readObject is the only producer of these maps.
                return new Fields((Map<String, Object>) map, child(field));
            }
            throw CalculationRequestException.invalid(child(field), "Ожидается объект JSON.");
        }

        private Object required(String field) {
            if (!has(field)) {
                throw CalculationRequestException.invalid(child(field), "Обязательное поле отсутствует.");
            }
            Object value = values.get(field);
            if (value == JsonToken.VALUE_NULL) {
                throw CalculationRequestException.invalid(child(field), "Значение null недопустимо.");
            }
            return value;
        }

        private String child(String field) {
            return path.isEmpty() ? field : path + "." + field;
        }
    }
}
