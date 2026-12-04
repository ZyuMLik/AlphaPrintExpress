package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculateOrderResult;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorOrderService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.ApiProblemDto.Code.*;

@RestController
public class CalculatorV2Controller {
    public static final String PATH = "/api/calculator/v2/calculate";

    private final CalculatorOrderService service;
    private final CalculationRequestReader reader = new CalculationRequestReader();
    private final CalculationRequestMapper requests = new CalculationRequestMapper();
    private final CalculationResponseMapper responses = new CalculationResponseMapper();

    public CalculatorV2Controller(CalculatorOrderService service) {
        this.service = service;
    }

    @PostMapping(PATH)
    public ResponseEntity<?> calculate(HttpServletRequest request) throws IOException {
        var type = singleHeader(request, HttpHeaders.CONTENT_TYPE, UNSUPPORTED_MEDIA_TYPE);
        var encoding = singleHeader(request, HttpHeaders.CONTENT_ENCODING, UNSUPPORTED_CONTENT_ENCODING);
        long length = declaredLength(request);
        var command = requests.map(reader.read(request.getInputStream(), length, type, encoding));
        var result = service.calculate(command, Optional.ofNullable(request.getUserPrincipal()));
        if (result instanceof CalculateOrderResult.Calculated calculated) {
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).cacheControl(CacheControl.noStore())
                    .body(responses.map(calculated));
        }

        return CalculatorV2ErrorHandler.response(DiagnosticMapper.rejection((CalculateOrderResult.Rejected) result));
    }

    private static String singleHeader(HttpServletRequest request, String name, ApiProblemDto.Code code) {
        var headers = request.getHeaders(name);
        if (!headers.hasMoreElements()) {
            return null;
        }
        var first = headers.nextElement();
        if (headers.hasMoreElements()) {
            throw new CalculationRequestException(code, name, Map.of(), "Повторяющийся заголовок запроса.");
        }
        return first;
    }

    private static long declaredLength(HttpServletRequest request) {
        String header = singleHeader(request, HttpHeaders.CONTENT_LENGTH, INVALID_REQUEST);
        if (header == null) {
            return request.getContentLengthLong();
        }
        if (request.getHeader(HttpHeaders.TRANSFER_ENCODING) != null) {
            throw invalidLength();
        }
        int start = 0;
        int end = header.length();
        while (start < end && isHeaderSpace(header.charAt(start))) {
            start++;
        }
        while (end > start && isHeaderSpace(header.charAt(end - 1))) {
            end--;
        }
        if (start == end) {
            throw invalidLength();
        }
        long length = 0;
        for (int i = start; i < end; i++) {
            int digit = header.charAt(i) - '0';
            if (digit < 0 || digit > 9) {
                throw invalidLength();
            }
            // Saturate on overflow so the reader rejects a valid but oversized declaration.
            length = length > (Long.MAX_VALUE - digit) / 10 ? Long.MAX_VALUE : length * 10 + digit;
        }
        return length;
    }

    private static boolean isHeaderSpace(char character) {
        return character == ' ' || character == '\t';
    }

    private static CalculationRequestException invalidLength() {
        return CalculationRequestException.invalid(HttpHeaders.CONTENT_LENGTH, "Некорректный заголовок Content-Length.");
    }
}
