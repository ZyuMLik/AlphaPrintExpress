package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.ReferenceDataUnavailable;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestControllerAdvice(assignableTypes = {CalculatorV2Controller.class, CalculatorReferenceController.class})
public class CalculatorV2ErrorHandler {
    @ExceptionHandler(CalculationRequestException.class)
    public ResponseEntity<ApiProblemDto> invalidRequest(CalculationRequestException failure) {
        return response(failure.problem());
    }

    @ExceptionHandler(ReferenceDataUnavailable.class)
    public ResponseEntity<ApiProblemDto> referenceUnavailable(ReferenceDataUnavailable failure) {
        var code = ApiProblemDto.Code.CONTEXT_UNAVAILABLE;
        boolean paper = failure.source() == ReferenceDataUnavailable.Source.PAPER;
        var diagnostic = new DiagnosticDto(code.name(), DiagnosticDto.Level.ERROR,
                paper ? DiagnosticDto.Stage.PRICING : DiagnosticDto.Stage.TECHNOLOGY,
                paper ? "paper" : "technology", null, Map.of(),
                paper ? "Каталог тарифных позиций бумаги недоступен." : "Технологические возможности недоступны.");
        return response(new ApiProblemDto(code, List.of(diagnostic)));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiProblemDto> accessDenied() {
        var code = ApiProblemDto.Code.ACCESS_DENIED;
        var diagnostic = new DiagnosticDto(code.name(), DiagnosticDto.Level.ERROR, DiagnosticDto.Stage.ACCESS,
                "access", null, Map.of(), "Действие недоступно для текущего пользователя.");
        return response(new ApiProblemDto(code, List.of(diagnostic)));
    }

    @ExceptionHandler({RuntimeException.class, IOException.class})
    public ResponseEntity<ApiProblemDto> unexpectedFailure() {
        return response(DiagnosticMapper.internalError());
    }

    static ResponseEntity<ApiProblemDto> response(ApiProblemDto problem) {
        return ResponseEntity.status(problem.status()).contentType(MediaType.APPLICATION_JSON)
                .cacheControl(CacheControl.noStore()).body(problem);
    }

}
