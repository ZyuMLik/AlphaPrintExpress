package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculateOrderCommand;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculateOrderResult;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorOrderService;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.ApiProblemDto.Code.*;
import static org.junit.jupiter.api.Assertions.*;

class CalculationRequestTest {
    private static final String JSON = "application/json";
    private static final int BODY_LIMIT = 16 * 1024;
    private static final String CARDS = """
            {
              "sheetMm":{"width":"324","height":"487"},
              "productMm":{"width":"50","height":"90"},
              "quantity":60,
              "intervalMm":"2.5",
              "paper":{"positionKey":"paper_prices:8","expectedName":"Мелованная","expectedDensityGsm":300},
              "chroma":"4+0",
              "lamination":{"kind":"ORDINARY","surface":"MATTE","thicknessMicrons":125},
              "operations":{"CUTTING":1},
              "priceList":"STANDARD",
              "mode":"PRO",
              "priceBasis":"PRODUCTION"
            }
            """;
    private final CalculationRequestReader reader = new CalculationRequestReader();
    private final CalculationRequestMapper mapper = new CalculationRequestMapper();

    @Test
    void controlOrderMapsExactlyToTheApplicationCommand() throws IOException {
        var command = calculate(CARDS);
        assertEquals(Optional.of(new CalculateOrderCommand.Dimensions(d("324"), d("487"))), command.sheet());
        assertEquals(new CalculateOrderCommand.Dimensions(d("50"), d("90")), command.product());
        assertEquals(d("60"), command.quantity());
        assertEquals(Optional.of(d("2.5")), command.intervalMm());
        assertEquals(new CalculateOrderCommand.PaperSelection("paper_prices:8", Optional.of("Мелованная"),
                Optional.of(d("300"))), command.paper());
        assertEquals(Pricing.Chroma.COLOR_ONE_SIDE, command.chroma());
        assertEquals(new CalculateOrderCommand.OrdinaryFilm(LaminateSpecification.Surface.MATTE, d("125")),
                command.lamination());
        assertEquals(Map.of(Pricing.Operation.CUTTING, d("1")), command.operationsPerProduct());
        assertEquals(TariffContext.Type.STANDARD, command.priceList());
        assertEquals(PricingEngine.Mode.PRO, command.mode());
        assertEquals(Pricing.PriceBasis.PRODUCTION, command.priceBasis());
        assertTrue(command.rollWidthMm().isEmpty());
        assertTrue(command.productOrientation().isEmpty());
        assertTrue(command.longSheetMultiplier().isEmpty());
    }

    @Test
    void noLaminationAcceptsOmittedExpectedAttributesEmptyOperationsAndEmptyOverrides() throws IOException {
        var command = calculate(addField(CARDS.replace("\"kind\":\"ORDINARY\",\"surface\":\"MATTE\",\"thicknessMicrons\":125",
                        "\"kind\":\"NONE\"")
                .replace(",\"expectedName\":\"Мелованная\",\"expectedDensityGsm\":300", "")
                .replace("\"CUTTING\":1", ""), "\"overrides\":{}"));
        assertInstanceOf(CalculateOrderCommand.NoLamination.class, command.lamination());
        assertEquals("paper_prices:8", command.paper().key());
        assertTrue(command.paper().expectedName().isEmpty());
        assertTrue(command.paper().expectedDensityGsm().isEmpty());
        assertTrue(command.operationsPerProduct().isEmpty());
        assertTrue(command.rollWidthMm().isEmpty());
        assertTrue(command.longSheetMultiplier().isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"4+0,COLOR_ONE_SIDE", "4+4,COLOR_BOTH_SIDES", "4+1,COLOR_AND_MONO",
            "1+0,MONO_ONE_SIDE", "1+1,MONO_BOTH_SIDES", "0+0,NO_PRINTING"})
    void mapsApprovedChromaCodes(String external, Pricing.Chroma expected) throws IOException {
        assertEquals(expected, calculate(CARDS.replace("4+0", external)).chroma());
    }

    @ParameterizedTest
    @CsvSource({"STANDARD,STANDARD", "STANDARD,AGENCY", "PRO,STANDARD", "PRO,AGENCY"})
    void modeAndPriceListAreIndependent(String mode, String list) throws IOException {
        var command = calculate(CARDS.replace("\"mode\":\"PRO\"", "\"mode\":\"" + mode + "\"")
                .replace("\"priceList\":\"STANDARD\"", "\"priceList\":\"" + list + "\""));
        assertEquals(PricingEngine.Mode.valueOf(mode), command.mode());
        assertEquals(TariffContext.Type.valueOf(list), command.priceList());
    }

    @ParameterizedTest
    @CsvSource({"silk-feel,28", "silk-feel-ultra-bond,42", "holographic,28"})
    void mapsSpecialMaterialByPublicKeyOnly(String key, int thickness) throws IOException {
        var command = calculate(CARDS.replace("\"kind\":\"ORDINARY\",\"surface\":\"MATTE\",\"thicknessMicrons\":125",
                "\"kind\":\"SPECIAL\",\"materialKey\":\"" + key + "\",\"thicknessMicrons\":" + thickness));
        assertEquals(new CalculateOrderCommand.SpecialFilm(key, BigDecimal.valueOf(thickness)), command.lamination());
    }

    @Test
    void mapsGlossyProAndPreservesExplicitMultiplierOfOneAndZeroOperation() throws IOException {
        var input = CARDS.replace("\"priceBasis\":\"PRODUCTION\"", "\"priceBasis\":\"COMMERCIAL\"")
                .replace("\"MATTE\"", "\"GLOSSY\"")
                .replace("\"CUTTING\":1", "\"CUTTING\":0,\"ROUND_CORNERS\":1,\"BADGE_HOLE\":1,"
                        + "\"CREASING\":2,\"FOLDING\":3,\"PERFORATION\":4,\"DRILLING\":2147483647");
        var command = calculate(addField(input, """
                "overrides":{"rollWidthMm":"305.00","productOrientation":"ROTATED_90","longSheetMultiplier":"1"}
                """));
        assertEquals(Pricing.PriceBasis.COMMERCIAL, command.priceBasis());
        assertEquals(new CalculateOrderCommand.OrdinaryFilm(LaminateSpecification.Surface.GLOSSY, d("125")),
                command.lamination());
        assertEquals(Optional.of(d("305.00")), command.rollWidthMm());
        assertEquals(Optional.of(LayoutInput.Orientation.ROTATED_90), command.productOrientation());
        assertEquals(Optional.of(BigDecimal.ONE), command.longSheetMultiplier());
        assertEquals(Map.of(Pricing.Operation.CUTTING, d("0"), Pricing.Operation.ROUND_CORNERS, d("1"),
                Pricing.Operation.BADGE_HOLE, d("1"), Pricing.Operation.CREASING, d("2"),
                Pricing.Operation.FOLDING, d("3"), Pricing.Operation.PERFORATION, d("4"),
                Pricing.Operation.DRILLING, d("2147483647")), command.operationsPerProduct());
    }

    @Test
    void validatesAuthorizationAndBusinessValuesIndependentlyInTheApplication() throws IOException {
        var service = new CalculatorOrderService(() -> fail("Нельзя читать настройки"),
                query -> fail("Нельзя читать тарифы"), (principal, action) -> true);
        var override = calculate(addField(CARDS.replace("\"mode\":\"PRO\"", "\"mode\":\"STANDARD\""), "\"overrides\":{\"longSheetMultiplier\":\"1\"}"));
        var denied = assertInstanceOf(CalculateOrderResult.Rejected.class, service.calculate(override, Optional.empty()));
        assertEquals(ACCESS_DENIED, ApiProblemDto.Code.forRejection(denied.reason()));
        var zero = calculate(CARDS.replace("\"quantity\":60", "\"quantity\":0"));
        var invalid = assertInstanceOf(CalculateOrderResult.Rejected.class, service.calculate(zero, Optional.empty()));
        assertEquals(INVALID_COMMAND, ApiProblemDto.Code.forRejection(invalid.reason()));
        assertEquals(BigDecimal.ZERO, calculate(interval("0")).intervalMm().orElseThrow());
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.500", "25e-1", "250E-2", "0.025E+2"})
    void keepsExactDecimalValueAndScale(String lexeme) throws IOException {
        var value = calculate(interval(lexeme)).intervalMm().orElseThrow();
        assertEquals(d(lexeme), value);
        assertEquals(0, d("2.5").compareTo(value));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1E-64", "1E+64", "0e-64", "0e+64", "0.000", "-0.00"})
    void acceptsBoundedExponentAndZeroSpellings(String lexeme) throws IOException {
        assertEquals(d(lexeme), calculate(interval(lexeme)).intervalMm().orElseThrow());
    }

    @Test
    void accepts64SignificantDigitsAndChecksTrailingZerosAsPrecision() throws IOException {
        String exact = "1" + "0".repeat(63);
        assertEquals(64, calculate(interval(exact)).intervalMm().orElseThrow().precision());
        assertProblem(interval(exact + "0"), JSON_LIMIT_EXCEEDED);
        assertProblem(interval("1." + "0".repeat(64)), JSON_LIMIT_EXCEEDED);
    }

    @Test
    void limitsExactDecimalLexemeBeforeBigDecimalConstruction() throws IOException {
        String allowed = "0." + "0".repeat(91) + "1".repeat(63) + "e100";
        assertEquals(160, allowed.length());
        assertEquals(d(allowed), calculate(interval(allowed)).intervalMm().orElseThrow());
        var problem = assertProblem(interval(allowed.replace("e100", "1e100")), JSON_LIMIT_EXCEEDED);
        assertEquals("160", problem.diagnostics().get(0).parameters().get(DiagnosticDto.Parameter.LIMIT));
        assertProblem(interval("1e" + "9".repeat(120)), JSON_LIMIT_EXCEEDED);
    }

    @Test
    void decimalChecksMatchBoundedBigDecimalReferenceAcrossScalesAndPrecisions() throws IOException {
        var random = new Random(721);
        for (int sample = 0; sample < 1500; sample++) {
            int length = random.nextInt(145) + 1;
            int zeroes = random.nextInt(length + 1);
            var fraction = new StringBuilder("0".repeat(zeroes));
            while (fraction.length() < length) {
                fraction.append(random.nextInt(10));
            }
            String lexeme = "0." + fraction + "e" + (random.nextInt(381) - 190);
            var reference = d(lexeme);
            if (reference.precision() <= 64 && Math.abs(reference.scale()) <= 64
                    && Math.abs(reference.precision() - 1 - reference.scale()) <= 64) {
                assertEquals(reference, calculate(interval(lexeme)).intervalMm().orElseThrow(), lexeme);
            } else {
                assertProblem(interval(lexeme), JSON_LIMIT_EXCEEDED);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"1E-65", "1E+65", "12e64", "1.0e-64", "0.00e-63", "9e-2147483648", "1e2147483648"})
    void rejectsScaleOrOrderOutsideTheApplicationLimit(String lexeme) {
        assertProblem(interval(lexeme), JSON_LIMIT_EXCEEDED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "2,5", "NaN", "Infinity", "+1", ".1", "1.", "001", "1e01", " 2", "2 ", "٢", "1e+"})
    void rejectsNonCanonicalOrNonDecimalStrings(String lexeme) {
        assertProblem(interval(lexeme), INVALID_REQUEST);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"60\"", "60.0", "60.25", "6e1", "2147483648", "-2147483649", "false", "null", "{}"})
    void rejectsWrongQuantityTokenOrUnrepresentableInteger(String token) {
        var problem = assertProblem(CARDS.replace("\"quantity\":60", "\"quantity\":" + token), INVALID_REQUEST);
        assertEquals("quantity", problem.diagnostics().get(0).field());
    }

    @Test
    void aJsonNumberCannotRepresentAnExactDecimalField() {
        var failure = assertProblem(CARDS.replace("\"intervalMm\":\"2.5\"", "\"intervalMm\":2.5"), INVALID_REQUEST);
        assertEquals("intervalMm", failure.diagnostics().get(0).field());
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"CUTTING\":2", "\"ROUND_CORNERS\":-1", "\"BADGE_HOLE\":2", "\"DRILLING\":-1",
            "\"CREASING\":1.25", "\"FOLDING\":1.0", "\"PERFORATION\":\"1\"", "\"DRILLING\":null",
            "\"FOLDING\":2147483648", "\"UNKNOWN\":1"})
    void rejectsInvalidOperations(String operations) {
        assertProblem(CARDS.replace("\"CUTTING\":1", operations), INVALID_REQUEST);
    }

    @Test
    void rejectsNullOrAbsentRequiredFieldsAndNullInOptionalFields() {
        assertProblem(CARDS.replace("\"quantity\":60,", ""), INVALID_REQUEST);
        assertProblem(CARDS.replace("\"width\":\"324\"", "\"width\":null"), INVALID_REQUEST);
        assertProblem(CARDS.replace("\"Мелованная\"", "null"), INVALID_REQUEST);
        assertProblem(CARDS.replace("300", "null"), INVALID_REQUEST);
        assertProblem(CARDS.replace("\"operations\":{\"CUTTING\":1}", "\"operations\":null"), INVALID_REQUEST);
        assertProblem(addField(CARDS, "\"overrides\":null"), INVALID_REQUEST);
        for (String field : new String[]{"rollWidthMm", "productOrientation", "longSheetMultiplier"}) {
            assertProblem(addField(CARDS, "\"overrides\":{\"" + field + "\":null}"), INVALID_REQUEST);
        }
    }

    @Test
    void omittedSheetAndIntervalAreAutomaticAndExplicitNullIsRejected() throws IOException {
        var noSheet = CARDS.replace("\"sheetMm\":{\"width\":\"324\",\"height\":\"487\"},", "");
        var command = calculate(noSheet.replace("\"intervalMm\":\"2.5\",", ""));
        assertTrue(command.sheet().isEmpty());
        assertTrue(command.intervalMm().isEmpty());
        assertProblem(addField(noSheet, "\"sheetMm\":null"), INVALID_REQUEST);
        assertProblem(CARDS.replace("\"intervalMm\":\"2.5\"", "\"intervalMm\":null"), INVALID_REQUEST);
    }

    @Test
    void rejectsUnknownEnumsAndNumericalOrdinals() {
        for (String invalid : List.of("0+4", "0+1", "1+4")) {
            assertProblem(CARDS.replace("4+0", invalid), INVALID_REQUEST);
        }
        assertProblem(CARDS.replace("\"4+0\"", "0"), INVALID_REQUEST);
        assertProblem(CARDS.replace("\"mode\":\"PRO\"", "\"mode\":\"standard\""), INVALID_REQUEST);
        assertProblem(CARDS.replace("\"mode\":\"PRO\"", "\"mode\":0"), INVALID_REQUEST);
        assertProblem(CARDS.replace("\"priceBasis\":\"PRODUCTION\"", "\"priceBasis\":\"AGENCY\""), INVALID_REQUEST);
        assertProblem(addField(CARDS, "\"overrides\":{\"productOrientation\":1}"), INVALID_REQUEST);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"kind\":\"NONE\",\"surface\":\"MATTE\"", "\"kind\":\"NONE\",\"thicknessMicrons\":125",
            "\"kind\":\"NONE\",\"materialKey\":\"silk-feel\"", "\"kind\":\"ORDINARY\",\"thicknessMicrons\":125",
            "\"kind\":\"ORDINARY\",\"surface\":\"MATTE\",\"thicknessMicrons\":125,\"materialKey\":\"silk-feel\"",
            "\"kind\":\"ORDINARY\",\"surface\":\"UNSPECIFIED\",\"thicknessMicrons\":125",
            "\"kind\":\"SPECIAL\",\"materialKey\":\"silk-feel\"", "\"kind\":\"SPECIAL\",\"thicknessMicrons\":28",
            "\"kind\":\"SPECIAL\",\"materialKey\":\"silk-feel\",\"surface\":\"MATTE\",\"thicknessMicrons\":28",
            "\"kind\":\"ORDINARY\",\"surface\":\"MATTE\",\"thicknessMicrons\":\"125\"", "\"kind\":\"POUCH\"",
            "\"kind\":\"SPECIAL\",\"materialKey\":\"silk-feel\",\"thicknessMicrons\":28,\"tariffName\":\"internal\""})
    void rejectsFieldsIncompatibleWithTheLaminationTag(String lamination) {
        assertProblem(CARDS.replace("\"kind\":\"ORDINARY\",\"surface\":\"MATTE\",\"thicknessMicrons\":125",
                lamination), INVALID_REQUEST);
    }

    @ParameterizedTest
    @ValueSource(strings = {"principal", "Principal", "permissions", "roles", "rates", "tariffSnapshot",
            "technologySnapshot", "allowedFeeds", "confirmedDensity", "plan", "price", "approval", "@class", "unknown"})
    void rejectsAllUnrecognizedRootFieldsWithoutEchoingTheInput(String field) {
        var problem = assertProblem(addField(CARDS, "\"" + field + "\":{\"value\":\"not in diagnostics\"}"), INVALID_REQUEST);
        assertEquals("body", problem.diagnostics().get(0).field());
        assertFalse(problem.toString().contains("not in diagnostics"));
    }

    @Test
    void enforcesAllNestedFieldAllowlists() {
        assertProblem(CARDS.replace("\"height\":\"487\"", "\"height\":\"487\",\"feed\":\"AS_GIVEN\""), INVALID_REQUEST);
        assertProblem(CARDS.replace("\"height\":\"90\"", "\"height\":\"90\",\"plan\":{}"), INVALID_REQUEST);
        assertProblem(CARDS.replace("\"expectedDensityGsm\":300", "\"expectedDensityGsm\":300,\"confirmedDensity\":300"),
                INVALID_REQUEST);
        assertProblem(addField(CARDS, "\"overrides\":{\"permissions\":{}}"), INVALID_REQUEST);
    }

    @Test
    void rejectsDuplicatedKeysOnEachLevelIncludingEscapedAliases() {
        assertProblem(addField(CARDS, "\"quantity\":61"), INVALID_JSON);
        assertProblem(CARDS.replace("\"width\":\"324\"", "\"width\":\"324\",\"\\u0077idth\":\"325\""), INVALID_JSON);
        assertProblem(CARDS.replace("\"expectedDensityGsm\":300", "\"expectedDensityGsm\":300,\"expectedDensityGsm\":300"),
                INVALID_JSON);
        assertProblem(CARDS.replace("\"CUTTING\":1", "\"CUTTING\":1,\"CUTTING\":0"), INVALID_JSON);
        assertProblem(addField(CARDS, "\"overrides\":{\"rollWidthMm\":\"305\",\"rollWidthMm\":\"330\"}"), INVALID_JSON);
    }

    @Test
    void rejectsSecondRootTrailingJunkAndNonJsonExtensions() {
        assertProblem(CARDS + "{}", INVALID_JSON);
        assertProblem(CARDS + " true", INVALID_JSON);
        assertProblem(CARDS + "\u0000", INVALID_JSON);
        assertProblem(CARDS.replace("\"quantity\":60", "'quantity':60"), INVALID_JSON);
        assertProblem(CARDS.replace("\"quantity\":60", "\"quantity\":060"), INVALID_JSON);
        assertProblem(CARDS.replace("\"quantity\":60", "\"quantity\":NaN"), INVALID_JSON);
        assertProblem(CARDS.substring(0, CARDS.lastIndexOf('}')), INVALID_JSON);
        assertProblem(CARDS.replace("\"quantity\":60,", "/* untrusted */ \"quantity\":60,"), INVALID_JSON);
        assertProblem("[]", INVALID_REQUEST);
        assertProblem("   ", INVALID_JSON);
    }

    @Test
    void checksRawBodyBoundaryWithAndWithoutDeclaredLength() throws IOException {
        byte[] full = raw(CARDS + " ".repeat(BODY_LIMIT - raw(CARDS).length));
        assertEquals(BODY_LIMIT, full.length);
        for (long declared : new long[]{-1, full.length, 1}) {
            assertEquals(60, reader.read(new ByteArrayInputStream(full), declared, JSON, null).quantity());
        }
        byte[] tooLarge = raw(new String(full, StandardCharsets.UTF_8) + " ");
        for (long declared : new long[]{-1, 0, BODY_LIMIT}) {
            assertEquals(413, failure(() -> reader.read(new ByteArrayInputStream(tooLarge), declared, JSON, null),
                    PAYLOAD_TOO_LARGE).status());
        }
        var body = new ByteArrayInputStream(new byte[BODY_LIMIT + 50]);
        failure(() -> reader.read(body, -1, JSON, null), PAYLOAD_TOO_LARGE);
        assertEquals(49, body.available());
    }

    @Test
    void rejectsDeclaredOverflowBeforeReadingTheStream() {
        InputStream unreadable = new InputStream() {
            @Override
            public int read() {
                return fail("Тело не должно читаться");
            }
        };
        failure(() -> reader.read(unreadable, BODY_LIMIT + 1, JSON, null), PAYLOAD_TOO_LARGE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/json", " Application/JSON \t", "application/json; charset=UTF-8",
            "application/json;profile=\"a;b\";charset=\"utf-8\"", "application/json; profile=calculator-v2"})
    void acceptsJsonMediaTypeWithValidParameters(String mediaType) throws IOException {
        assertEquals(60, reader.read(new ByteArrayInputStream(raw(CARDS)), -1, mediaType, " Identity ").quantity());
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/json", "application/x-json", "application/problem+json", "application/json;",
            "application/json; broken", "application/json; charset=UTF-16",
            "application/json; charset=UTF-8; CHARSET=UTF-8", "application/json, text/plain",
            "application/json; p=\"unterminated", "application/json; p=\"line\nbreak\""})
    void rejectsUnsupportedOrMalformedMediaType(String mediaType) {
        assertEquals(415, failure(() -> reader.read(new ByteArrayInputStream(raw(CARDS)), -1, mediaType, null),
                UNSUPPORTED_MEDIA_TYPE).status());
    }

    @ParameterizedTest
    @ValueSource(strings = {"gzip", "deflate", "br", "identity, gzip", "", "identity; q=1"})
    void rejectsCompressedAndAmbiguousContentEncodings(String encoding) {
        assertEquals(415, failure(() -> reader.read(new ByteArrayInputStream(raw(CARDS)), -1, JSON, encoding),
                UNSUPPORTED_CONTENT_ENCODING).status());
    }

    @Test
    void rejectsMissingMediaTypeAndMalformedUtf8() {
        failure(() -> reader.read(new ByteArrayInputStream(raw(CARDS)), -1, null, null), UNSUPPORTED_MEDIA_TYPE);
        byte[] misencoded = raw(CARDS);
        for (int i = 0; i < misencoded.length; i++) {
            if ((misencoded[i] & 0x80) != 0) {
                misencoded[i] = (byte) 0xff;
                break;
            }
        }
        failure(() -> reader.read(new ByteArrayInputStream(misencoded), -1, JSON, null), INVALID_JSON);
    }

    @Test
    void limitsDepthAndTokenCountBeforeSchemaAnalysis() {
        assertProblem(wrapped(8), INVALID_REQUEST);
        assertProblem(wrapped(9), JSON_LIMIT_EXCEEDED);

        String atLimit = objectFields(127);
        assertProblem("{" + atLimit + "}", INVALID_REQUEST); // 2 object tokens + 254 field/value tokens.
        assertProblem("{" + objectFields(126) + ",\"nested\":{}}", JSON_LIMIT_EXCEEDED); // 257
    }

    @Test
    void checksExactDecodedStringAndNameLengthsAndNumericLexemeLength() throws IOException {
        String nameAtLimit = "ё".repeat(256);
        assertEquals(Optional.of(nameAtLimit), calculate(CARDS.replace("Мелованная", nameAtLimit)).paper().expectedName());
        assertProblem(CARDS.replace("Мелованная", nameAtLimit + "ё"), JSON_LIMIT_EXCEEDED);
        assertEquals(Optional.of("a".repeat(256)), calculate(CARDS.replace("Мелованная", "\\u0061".repeat(256)))
                .paper().expectedName());
        assertProblem(CARDS.replace("Мелованная", "\\u0061".repeat(257)), JSON_LIMIT_EXCEEDED);
        assertProblem("{\"" + "f".repeat(64) + "\":1}", INVALID_REQUEST);
        assertProblem("{\"" + "f".repeat(65) + "\":1}", JSON_LIMIT_EXCEEDED);
        assertProblem(CARDS.replace("\"quantity\":60", "\"quantity\":" + "9".repeat(160)), INVALID_REQUEST);
        assertProblem(CARDS.replace("\"quantity\":60", "\"quantity\":-" + "9".repeat(160)), JSON_LIMIT_EXCEEDED);
        assertProblem(CARDS.replace("\"quantity\":60", "\"quantity\":1." + "9".repeat(159)), JSON_LIMIT_EXCEEDED);
    }

    private static String objectFields(int count) {
        return IntStream.range(0, count).mapToObj(index -> "\"x" + index + "\":0").collect(Collectors.joining(","));
    }

    private static String wrapped(int depth) {
        return "{\"nested\":".repeat(depth - 1) + "{}" + "}".repeat(depth - 1);
    }

    private static String addField(String json, String field) {
        return json.substring(0, json.lastIndexOf('}')) + "," + field + "}";
    }

    private static String interval(String lexeme) {
        return CARDS.replace("\"intervalMm\":\"2.5\"", "\"intervalMm\":\"" + lexeme + "\"");
    }

    private CalculateOrderCommand calculate(String json) throws IOException {
        return mapper.map(reader.read(new ByteArrayInputStream(raw(json)), -1, JSON, null));
    }

    private ApiProblemDto assertProblem(String json, ApiProblemDto.Code code) {
        return failure(() -> calculate(json), code);
    }

    private static ApiProblemDto failure(org.junit.jupiter.api.function.Executable action, ApiProblemDto.Code code) {
        var problem = assertThrows(CalculationRequestException.class, action).problem();
        assertEquals(code, problem.code(), problem::toString);
        var issue = problem.diagnostics().get(0);
        assertEquals(DiagnosticDto.Stage.REQUEST, issue.stage());
        assertEquals(DiagnosticDto.Level.ERROR, issue.level());
        assertFalse(issue.message().isBlank());
        return problem;
    }

    private static byte[] raw(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }
}
