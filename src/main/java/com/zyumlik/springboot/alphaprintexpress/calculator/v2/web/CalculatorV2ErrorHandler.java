package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.io.IOException;

@RestControllerAdvice(assignableTypes = CalculatorV2Controller.class)
public class CalculatorV2ErrorHandler {
    @ExceptionHandler(CalculationRequestException.class)
    public ResponseEntity<ApiProblemDto> invalidRequest(CalculationRequestException failure) {
        return response(failure.problem());
    }

    @ExceptionHandler({RuntimeException.class, IOException.class})
    public ResponseEntity<ApiProblemDto> unexpectedFailure() {
        return response(DiagnosticMapper.internalError());
    }

    static ResponseEntity<ApiProblemDto> response(ApiProblemDto problem) {
        return ResponseEntity.status(problem.status()).contentType(MediaType.APPLICATION_JSON).body(problem);
    }
}
