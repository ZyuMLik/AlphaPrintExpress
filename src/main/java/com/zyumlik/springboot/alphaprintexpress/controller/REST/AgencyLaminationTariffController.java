package com.zyumlik.springboot.alphaprintexpress.controller.REST;

import com.zyumlik.springboot.alphaprintexpress.dto.AgencyLaminationTariffUpdate;
import com.zyumlik.springboot.alphaprintexpress.service.PricesService.AgencyLaminationTariffEditor;
import jakarta.persistence.PersistenceException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

@RestController
public class AgencyLaminationTariffController {
    public static final String PATH = "/api/prices/lamination/agency";
    private static final Pattern CANONICAL_ID = Pattern.compile("[1-9][0-9]{0,9}");
    private final AgencyLaminationTariffEditor editor;

    public AgencyLaminationTariffController(AgencyLaminationTariffEditor editor) {
        this.editor = editor;
    }

    @PutMapping(path = PATH + "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<?> update(@PathVariable String id, @RequestBody AgencyLaminationTariffUpdate request,
                                    HttpServletRequest http) {
        var accepted = acceptedTypes(http);
        if (qualityFor(accepted, MediaType.APPLICATION_JSON) == 0) {
            return ResponseEntity.status(HttpStatus.NOT_ACCEPTABLE).build();
        }

        if (!CANONICAL_ID.matcher(id).matches()) {
            return invalidRequest(http);
        }
        int rowId;
        try {
            rowId = Integer.parseInt(id);
        } catch (NumberFormatException overflow) {
            return invalidRequest(http);
        }

        var result = editor.update(rowId, request);
        if (result.isEmpty()) {
            return problemResponse(accepted, problem(HttpStatus.NOT_FOUND, "AGENCY_LAMINATION_NOT_FOUND",
                    "Тарифная строка не найдена."));
        }
        var outcome = result.get();
        if (outcome.conflict()) {
            var conflict = problem(HttpStatus.CONFLICT, "AGENCY_LAMINATION_CONFLICT", "Тарифы уже изменились.");
            conflict.setProperty("current", outcome.row());
            return problemResponse(accepted, conflict);
        }
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(outcome.row());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> invalidRequest(HttpServletRequest request) {
        return problemResponse(acceptedTypes(request), problem(HttpStatus.BAD_REQUEST, "INVALID_AGENCY_LAMINATION_REQUEST",
                "Проверьте идентификатор и оба набора тарифов."));
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, PersistenceException.class})
    ResponseEntity<ProblemDetail> persistenceFailure(HttpServletRequest request) {
        return problemResponse(acceptedTypes(request), problem(HttpStatus.INTERNAL_SERVER_ERROR,
                "AGENCY_LAMINATION_WRITE_FAILED", "Сохранить тарифы не удалось."));
    }

    private static List<MediaType> acceptedTypes(HttpServletRequest request) {
        return MediaType.parseMediaTypes(Collections.list(request.getHeaders(HttpHeaders.ACCEPT)));
    }

    private static double qualityFor(List<MediaType> accepted, MediaType representation) {
        if (accepted.isEmpty()) {
            return 1;
        }
        int specificity = -1;
        double quality = 0;
        for (var range : accepted) {
            if (!range.includes(representation)
                    || !range.getParameters().keySet().stream().allMatch("q"::equalsIgnoreCase)) {
                continue;
            }
            int current = range.isWildcardType() ? 0 : range.getSubtype().equals("*") ? 1
                    : range.isWildcardSubtype() ? 2 : 3;
            // A more specific range controls the quality, including an explicit q=0.
            if (current > specificity) {
                specificity = current;
                quality = range.getQualityValue();
            } else if (current == specificity) {
                quality = Math.max(quality, range.getQualityValue());
            }
        }
        return quality;
    }

    private static ResponseEntity<ProblemDetail> problemResponse(List<MediaType> accepted, ProblemDetail problem) {
        double json = qualityFor(accepted, MediaType.APPLICATION_JSON);
        double problemJson = qualityFor(accepted, MediaType.APPLICATION_PROBLEM_JSON);
        if (json == 0 && problemJson == 0) {
            return ResponseEntity.status(problem.getStatus()).build();
        }
        MediaType type = problemJson >= json ? MediaType.APPLICATION_PROBLEM_JSON : MediaType.APPLICATION_JSON;
        return ResponseEntity.status(problem.getStatus()).contentType(type).body(problem);
    }

    private static ProblemDetail problem(HttpStatus status, String code, String detail) {
        var result = ProblemDetail.forStatusAndDetail(status, detail);
        result.setProperty("code", code);
        return result;
    }
}
