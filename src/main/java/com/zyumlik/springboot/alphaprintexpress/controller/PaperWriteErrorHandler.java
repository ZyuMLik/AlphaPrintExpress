package com.zyumlik.springboot.alphaprintexpress.controller;

import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperRestController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperEditorController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.PaperDeleteController;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteException;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteModeException;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PessimisticLockException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.sql.SQLException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {PaperController.class, PaperRestController.class,
        PaperEditorController.class, PaperDeleteController.class})
public class PaperWriteErrorHandler {
    @ExceptionHandler(PaperWriteModeException.class)
    ProblemDetail disabledWrite(PaperWriteModeException error) {
        HttpStatus status = error.code() == PaperWriteModeException.Code.PAPER_WRITES_PAUSED
                ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.CONFLICT;
        return problem(status, error.code().name(), error.getMessage());
    }

    @ExceptionHandler(PaperWriteException.class)
    ProblemDetail rejectedWrite(PaperWriteException error, HttpServletRequest request) {
        if (error.reason() == PaperWriteException.Reason.NOT_FOUND) {
            return problem(HttpStatus.NOT_FOUND, error.reason().name(), error.getMessage());
        }
        ProblemDetail result = problem(HttpStatus.UNPROCESSABLE_ENTITY, error.reason().name(), error.getMessage());
        boolean protectedEditor = request.getRequestURI().startsWith(request.getContextPath() + PaperEditorController.PATH + "/");
        String field = error.reason() == PaperWriteException.Reason.UNKNOWN_OFFICE
                ? (protectedEditor ? "metadata.officeId" : "officePaper.id")
                : (protectedEditor ? "delta" : "sheets");
        result.setProperty("field", field);
        return result;
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ProblemDetail invalidFields() {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_PAPER_FIELDS", "Проверьте поля бумаги");
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, LockTimeoutException.class,
            PessimisticLockException.class, jakarta.persistence.QueryTimeoutException.class})
    ProblemDetail persistenceFailure(RuntimeException error) {
        boolean integrityViolation = false;
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof PessimisticLockingFailureException || cause instanceof QueryTimeoutException
                    || cause instanceof TransactionTimedOutException || cause instanceof PessimisticLockException
                    || cause instanceof LockTimeoutException || cause instanceof jakarta.persistence.QueryTimeoutException
                    || cause instanceof SQLException sql && (sql.getErrorCode() == 1205 || sql.getErrorCode() == 1213)) {
                return problem(HttpStatus.CONFLICT, "PAPER_LOCK_CONFLICT", "Сохранение заблокировано. Проверьте актуальные данные");
            }
            if (cause instanceof DataIntegrityViolationException) {
                integrityViolation = true;
            }
        }
        if (integrityViolation) {
            return problem(HttpStatus.CONFLICT, "PAPER_WRITE_CONFLICT", "Данные бумаги или журнала не удалось сохранить");
        }
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "PAPER_WRITE_UNAVAILABLE", "Проверьте результат сохранения перед повтором");
    }

    private static ProblemDetail problem(HttpStatus status, String code, String detail) {
        ProblemDetail result = ProblemDetail.forStatusAndDetail(status, detail);
        result.setProperty("code", code);
        return result;
    }
}
