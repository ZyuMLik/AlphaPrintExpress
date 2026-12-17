package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculateOrderResult;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffCatalog;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FullYield;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.DiagnosticDto.Level.ERROR;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.DiagnosticDto.Level.WARNING;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.DiagnosticDto.Parameter.*;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.DiagnosticDto.Stage.*;

final class DiagnosticMapper {
    private static final Pattern WIDTH = Pattern.compile("[0-9]{1,65}(?:\\.[0-9]{1,64})?");
    private static final Pattern PAPER_KEY = Pattern.compile("paper_prices:[1-9][0-9]{0,9}");
    private static final Pattern TIER = Pattern.compile("[1-9][0-9]{0,3}");

    private DiagnosticMapper() {}

    static ApiProblemDto rejection(CalculateOrderResult.Rejected rejection) {
        var code = ApiProblemDto.Code.forRejection(rejection.reason());
        return switch (rejection.reason()) {
            case INVALID_INPUT -> new ApiProblemDto(code, issues(rejection.issues(), ERROR, REQUEST, null));
            case TECHNOLOGY_UNAVAILABLE -> new ApiProblemDto(code, issues(rejection.issues(), ERROR, TECHNOLOGY, null));
            case PAPER_PROFILE_UNAVAILABLE -> {
                var diagnostics = new ArrayList<DiagnosticDto>();
                diagnostics.add(paperProfileUnavailable(ERROR));
                diagnostics.addAll(issues(rejection.issues(), ERROR, TECHNOLOGY, null));
                yield new ApiProblemDto(code, diagnostics);
            }
            case ACCESS_DENIED -> new ApiProblemDto(code, List.of(diagnostic(code.name(), ERROR, ACCESS,
                    "access", null, Map.of(), "Действие недоступно для выбранного режима или пользователя.")));
            case ACTIVE_TRANSACTION -> internalError();
        };
    }

    static ApiProblemDto internalError() {
        var code = ApiProblemDto.Code.INTERNAL_ERROR;
        return new ApiProblemDto(code, List.of(diagnostic(code.name(), ERROR, SERVER,
                null, null, Map.of(), "Не удалось выполнить расчёт из-за ошибки сервера.")));
    }

    static List<DiagnosticDto> issues(List<CalculationIssue> issues, DiagnosticDto.Level level, DiagnosticDto.Stage stage,
                                      CalculationRequestDto.PriceBasis basis) {
        return issues.stream().map(issue -> issue(issue, level, stage, basis)).toList();
    }

    static List<DiagnosticDto> failure(List<CalculationIssue> issues, String kind, DiagnosticDto.Stage stage,
                                       CalculationRequestDto.PriceBasis basis) {
        var projected = new ArrayList<>(issues(issues, ERROR, stage, basis));
        if (kind != null) {
            String message = switch (kind) {
                case "INVALID_INPUT" -> "Входные данные не позволяют выполнить этот расчёт.";
                case "DATA_UNAVAILABLE" -> "Для расчёта не хватает подтверждённых данных.";
                case "INFEASIBLE" -> "Изготовление по этому варианту невозможно.";
                default -> throw new IllegalArgumentException("Unknown calculation failure kind");
            };
            projected.add(diagnostic(kind, ERROR, stage, null, basis, Map.of(), message));
        }
        return projected;
    }

    static DiagnosticDto paperProfileUnavailable(DiagnosticDto.Level level) {
        return diagnostic("PAPER_PROFILE_UNAVAILABLE", level, TECHNOLOGY, "paper", null, Map.of(),
                "Не удалось подтвердить физический формат выбранного материала.");
    }

    static DiagnosticDto sra3SheetOverride() {
        return diagnostic("SRA3_SHEET_OVERRIDE", WARNING, TECHNOLOGY, "sheetMm", null, Map.of(),
                "Выбранный материал поставляется в формате SRA3 (320×450 мм). Указанный вручную размер листа "
                        + "отличается от стандартного формата материала. Проверьте возможность производства.");
    }

    static DiagnosticDto fullYieldUnavailable(FullYield.Unavailable failure) {
        if (failure == FullYield.Unavailable.QUANTITY_LIMIT_EXCEEDED) {
            return diagnostic("FULL_YIELD_QUANTITY_LIMIT_EXCEEDED", WARNING, PLANNING, "fullYield.quantity",
                    CalculationRequestDto.PriceBasis.PRODUCTION, Map.of(LIMIT, Integer.toString(Integer.MAX_VALUE)),
                    "Полный тираж превышает максимально допустимое количество изделий.");
        }
        return diagnostic("FULL_YIELD_PLAN_UNAVAILABLE", WARNING, PLANNING, null,
                CalculationRequestDto.PriceBasis.PRODUCTION, Map.of(),
                "Не удалось подтвердить производственный план для полного тиража.");
    }

    static DiagnosticDto rollWarning(CalculationIssue issue) {
        return issue(issue, WARNING, PLANNING, CalculationRequestDto.PriceBasis.COMMERCIAL);
    }

    private static DiagnosticDto issue(CalculationIssue issue, DiagnosticDto.Level level, DiagnosticDto.Stage stage,
                                        CalculationRequestDto.PriceBasis basis) {
        String field = issue.field().map(DiagnosticMapper::field).orElse(null);
        if ("paper".equals(field) && stalePaper(issue)) {
            return diagnostic("STALE_PAPER_SELECTION", level, stage, "paper", basis, Map.of(),
                    "Характеристики выбранной бумаги изменились. Обновите каталог и выберите позицию снова.");
        }
        String text = issue.code() == CalculationIssue.Code.NO_AUTOMATIC_SHEET_FITS
                && "SRA3".equals(issue.parameters().get("paperFormat"))
                ? "Изделие не помещается на листе SRA3 (320×450 мм). Проверьте чистовые размеры и ориентацию."
                : message(issue.code());
        return diagnostic(issue.code().name(), level, stage, field, basis, parameters(issue), text);
    }

    private static boolean stalePaper(CalculationIssue issue) {
        return switch (issue.code()) {
            case INVALID_VALUE -> TariffCatalog.isPaperExpectationMismatch(issue);
            case MISSING_RATE -> {
                String requested = issue.parameters().get("requested");
                yield requested != null && requested.length() <= 23 && PAPER_KEY.matcher(requested).matches();
            }
            default -> false;
        };
    }

    private static String field(String field) {
        return switch (field) {
            case "sheet.widthMm" -> "sheetMm.width";
            case "sheet.heightMm" -> "sheetMm.height";
            case "product.widthMm", "widthMm" -> "productMm.width";
            case "product.heightMm", "heightMm" -> "productMm.height";
            case "paper.key" -> "paper.positionKey";
            case "rollWidthMm", "productOrientation", "longSheetMultiplier" -> "overrides." + field;
            case "paperGramsPerSquareMetre" -> "mass.paper";
            case "laminateDensity" -> "mass.laminate";
            case "lamination.tariffName" -> "lamination";
            case "lamination.rollCatalog", "lamination.rollPriority", "lamination.widthPolicy", "lamination.roll" -> "lamination";
            case "lamination.feedOrientation", "feedOrientation" -> "lamination.feedOrientation";
            case "command", "sheet", "product", "quantity", "intervalMm", "paper", "paper.expectedName", "paper.expectedDensityGsm",
                 "chroma", "chroma.COLOR", "chroma.MONOCHROME", "lamination", "lamination.thicknessMicrons",
                 "lamination.surface", "lamination.materialKey", "operations", "operations.CUTTING",
                 "operations.ROUND_CORNERS", "operations.BADGE_HOLE", "operations.CREASING", "operations.FOLDING",
                 "operations.PERFORATION", "operations.DRILLING", "priceList", "mode", "priceBasis",
                 "layout", "tariffs", "technology" -> field;
            default -> null;
        };
    }

    private static Map<DiagnosticDto.Parameter, String> parameters(CalculationIssue issue) {
        var result = new EnumMap<DiagnosticDto.Parameter, String>(DiagnosticDto.Parameter.class);
        switch (issue.code()) {
            case COMMERCIAL_ASSUMPTION -> {
                put(result, ASSUMED_WIDTH_MM, issue.parameters().get("assumedWidthMm"), WIDTH, 130);
                put(result, ACTUAL_WIDTH_MM, issue.parameters().get("actualWidthMm"), WIDTH, 130);
            }
            case MISSING_RATE, AMBIGUOUS_RATE, INVALID_RATE ->
                    put(result, TIER_MINIMUM_SHEETS, issue.parameters().get("tier"), TIER, 4);
            case INVALID_VALUE -> {
                if ("decimalRepresentationLimit".equals(issue.parameters().get("reason"))
                        && "64".equals(issue.parameters().get("limit"))) {
                    result.put(LIMIT, "64");
                }
            }
            default -> { }
        }
        return result;
    }

    private static void put(Map<DiagnosticDto.Parameter, String> parameters, DiagnosticDto.Parameter key, String value,
                            Pattern format, int maxLength) {
        if (value != null && value.length() <= maxLength && format.matcher(value).matches()) {
            parameters.put(key, value);
        }
    }

    private static DiagnosticDto diagnostic(String code, DiagnosticDto.Level level, DiagnosticDto.Stage stage, String field,
                                             CalculationRequestDto.PriceBasis basis,
                                             Map<DiagnosticDto.Parameter, String> parameters, String message) {
        return new DiagnosticDto(code, level, stage, field, basis, parameters, message);
    }

    private static String message(CalculationIssue.Code code) {
        return switch (code) {
            case INVALID_VALUE -> "Значение поля недопустимо.";
            case MISSING_SETTING -> "Не хватает серверной настройки для расчёта.";
            case MISSING_RATE -> "Обязательная ставка отсутствует.";
            case AMBIGUOUS_RATE -> "Невозможно однозначно выбрать тариф.";
            case RATE_SOURCE_NOT_LOADED -> "Необходимый прайс отсутствует в тарифном снимке.";
            case RATE_READ_FAILED -> "Не удалось получить согласованные тарифные данные.";
            case INVALID_RATE -> "Обязательная ставка содержит недопустимое значение.";
            case DOES_NOT_FIT -> "Изделие не помещается на листе при заданных условиях.";
            case NO_AUTOMATIC_SHEET_FITS -> "Изделие не помещается ни на основном, ни на длинном листе. Проверьте чистовые размеры и ориентацию.";
            case FEED_ORIENTATION_UNSUPPORTED -> "Для этого варианта нет разрешённого направления подачи.";
            case LAYOUT_LIMIT_EXCEEDED -> "Размер сетки превышает технический предел расчёта.";
            case COMPATIBILITY_LAYOUT -> "Раскладка рассчитана по профилю совместимости.";
            case ROLL_CATALOG_UNAVAILABLE -> "Список доступных рулонов неизвестен.";
            case NO_COMPATIBLE_ROLL -> "Подходящего производственного рулона нет.";
            case AMBIGUOUS_ROLL_PRIORITY -> "Невозможно однозначно выбрать производственный рулон.";
            case CONFLICTING_ROLL_MATERIAL -> "Характеристики позиции рулона противоречат друг другу.";
            case UNCONFIRMED_PRODUCTION_PLAN -> "Производственную раскладку не удалось подтвердить.";
            case INCOMPLETE_LAMINATION_COVERAGE -> "Плёнка не покрывает все изделия полностью.";
            case LAMINATION_COVERAGE_REVIEW_REQUIRED -> "Полное покрытие изделий плёнкой требует проверки.";
            case LAMINATION_LIMIT_EXCEEDED -> "Расход плёнки превышает технический предел расчёта.";
            case MASS_LIMIT_EXCEEDED -> "Масса превышает технический предел расчёта.";
            case MANUAL_CUT -> "Для раскладки требуется ручная резка.";
            case COMMERCIAL_ASSUMPTION -> "Коммерческий и фактический рулоны различаются по ширине.";
        };
    }
}
