package com.zyumlik.springboot.alphaprintexpress.controller.REST;

import com.zyumlik.springboot.alphaprintexpress.config.AgencyTariffHttp;
import com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails;
import com.zyumlik.springboot.alphaprintexpress.dto.AgencyLaminationTariffUpdate;
import com.zyumlik.springboot.alphaprintexpress.service.PricesService.AgencyTariffOperations;
import jakarta.persistence.PersistenceException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.*;

@RestController
public class AgencyLaminationTariffController {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AgencyLaminationTariffController.class);
    public static final String PATH = AgencyTariffHttp.PATH;
    private final AgencyTariffOperations operations;

    public AgencyLaminationTariffController(AgencyTariffOperations operations) {
        this.operations = operations;
    }

    @PutMapping(path = PATH + "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<?> update(@PathVariable String id, @RequestBody AgencyLaminationTariffUpdate request,
                                    HttpServletRequest http, @AuthenticationPrincipal MyUserDetails account) {
        return execute(id, request, http, account, false);
    }

    @PostMapping(path = PATH + AgencyTariffHttp.RECONCILE, consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<?> reconcile(@PathVariable String id, @RequestBody AgencyLaminationTariffUpdate request,
                                       HttpServletRequest http, @AuthenticationPrincipal MyUserDetails account) {
        return execute(id, request, http, account, true);
    }

    private ResponseEntity<?> execute(String id, AgencyLaminationTariffUpdate request, HttpServletRequest http,
                                      MyUserDetails account, boolean reconcile) {
        if (AgencyTariffHttp.quality(AgencyTariffHttp.accept(http), MediaType.APPLICATION_JSON) == 0) {
            return problem(http, 406, "NOT_ACCEPTABLE", null);
        }
        int expected = AgencyTariffHttp.id(AgencyTariffHttp.header(http, AgencyTariffHttp.EXPECTED));
        var instance = AgencyTariffHttp.uuid(AgencyTariffHttp.header(http, AgencyTariffHttp.ACCOUNT_INSTANCE));
        var tariff = AgencyTariffHttp.uuid(AgencyTariffHttp.header(http, AgencyTariffHttp.TARIFF_INSTANCE));
        var key = AgencyTariffHttp.uuid(AgencyTariffHttp.header(http, AgencyTariffHttp.KEY));
        if (!"1".equals(AgencyTariffHttp.header(http, AgencyTariffHttp.OPERATION_FORMAT))) {
            return problem(http, 400, "UNSUPPORTED_OPERATION_FORMAT", null);
        }
        if (account == null) return problem(http, 401, "AUTHENTICATION_REQUIRED", null);
        if (account.getAccountId() != expected || !instance.equals(account.getAccountInstanceUuid())) {
            return problem(http, 403, "ACCOUNT_CHANGED", null);
        }
        var result = operations.execute(new AgencyTariffOperations.Command(key, expected, instance,
                AgencyTariffHttp.id(id), tariff, request), reconcile);
        if (reconcile || result.operation().state() == AgencyTariffOperations.State.APPLIED) {
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(result);
        }
        int status = result.operation().state() == AgencyTariffOperations.State.FAILED ? 404 : 409;
        return problem(http, status, result.operation().code(), result);
    }

    @ExceptionHandler(AgencyTariffHttp.HeaderException.class)
    ResponseEntity<?> invalidHeader(AgencyTariffHttp.HeaderException failure, HttpServletRequest request) {
        return problem(request, failure.status(), "INVALID_OPERATION_HEADER", null);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, IllegalArgumentException.class})
    ResponseEntity<?> invalidRequest(HttpServletRequest request) {
        return problem(request, 400, "INVALID_AGENCY_LAMINATION_REQUEST", null);
    }

    @ExceptionHandler(AgencyTariffOperations.BindingException.class)
    ResponseEntity<?> binding(AgencyTariffOperations.BindingException failure, HttpServletRequest request) {
        int status = failure.reason() == AgencyTariffOperations.Rejection.OPERATION_NOT_FOUND ? 404 : 409;
        return problem(request, status, failure.reason().name(), null);
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, PersistenceException.class, IllegalStateException.class,
            jakarta.validation.ConstraintViolationException.class})
    ResponseEntity<?> persistenceFailure(RuntimeException failure, HttpServletRequest request) {
        var diagnosticId = java.util.UUID.randomUUID();
        log.warn("Agency tariff operation unresolved, diagnostic={}, reason={}", diagnosticId,
                failure.getClass().getSimpleName());
        var type = AgencyTariffHttp.problemType(request);
        if (type == null) return ResponseEntity.status(503).build();
        var body = ProblemDetail.forStatus(HttpStatusCode.valueOf(503));
        body.setProperty("code", "OPERATION_UNRESOLVED");
        body.setProperty("diagnosticId", diagnosticId);
        return ResponseEntity.status(503).contentType(type).body(body);
    }

    private static ResponseEntity<?> problem(HttpServletRequest request, int status, String code,
                                             AgencyTariffOperations.Reply reply) {
        var response = ResponseEntity.status(status);
        if ("ACCOUNT_CHANGED".equals(code)) response.header("X-APE-Request-Error", "account-changed");
        var type = AgencyTariffHttp.problemType(request);
        if (type == null) return response.build();
        var body = ProblemDetail.forStatus(HttpStatusCode.valueOf(status));
        body.setProperty("code", code);
        if (reply != null) {
            body.setProperty("operation", reply.operation());
            body.setProperty("current", reply.current());
        }
        return response.contentType(type).body(body);
    }
}
