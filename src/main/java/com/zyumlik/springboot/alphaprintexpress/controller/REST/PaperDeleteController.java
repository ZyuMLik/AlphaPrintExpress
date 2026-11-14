package com.zyumlik.springboot.alphaprintexpress.controller.REST;

import com.zyumlik.springboot.alphaprintexpress.dto.PaperDeleteRequest;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperEditorSnapshot;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperOperationRepository.SavedResponse;
import com.zyumlik.springboot.alphaprintexpress.service.PaperDeleteService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperEditorException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import static com.zyumlik.springboot.alphaprintexpress.service.PaperEditorException.Code.INVALID_PAPER_REQUEST;
import static com.zyumlik.springboot.alphaprintexpress.service.PaperEditorException.Code.PRECONDITION_REQUIRED;

@RestController
@RequestMapping(PaperEditorController.PATH)
@ConditionalOnProperty(prefix = "ape.papers", name = "write-mode", havingValue = "protected")
public class PaperDeleteController {
    private static final Pattern UUID_V4 = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}", Pattern.CASE_INSENSITIVE);
    private static final Pattern VERSION = Pattern.compile("0|[1-9][0-9]{0,18}");
    private final PaperDeleteService deletes;

    public PaperDeleteController(PaperDeleteService deletes) {
        this.deletes = deletes;
    }

    @GetMapping("/{id}/delete-preview")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public ResponseEntity<PaperEditorSnapshot> preview(@PathVariable int id) {
        requirePaperId(id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(deletes.get(id));
    }

    @DeleteMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public ResponseEntity<byte[]> delete(@PathVariable int id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody PaperDeleteRequest body) {
        requirePaperId(id);
        UUID operationKey = operationKey(key);
        long version = version(body.expectedVersion());
        SavedResponse saved = deletes.delete(id, operationKey, version, body.expectedOfficeId());
        return ResponseEntity.status(saved.status()).cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(saved.contentType())).body(saved.body());
    }

    private static void requirePaperId(int id) {
        if (id <= 0) throw invalid("Укажите положительный идентификатор бумаги.", "id");
    }

    private static UUID operationKey(String key) {
        if (key == null) throw missing("Укажите заголовок Idempotency-Key.", "Idempotency-Key");
        if (!UUID_V4.matcher(key).matches()) throw invalid("Ключ операции должен быть UUID v4.", "Idempotency-Key");
        return UUID.fromString(key);
    }

    private static long version(String value) {
        if (value == null) throw missing("Укажите ожидаемую версию бумаги.", "expectedVersion");
        if (!VERSION.matcher(value).matches()) throw invalid("Версия должна быть строкой с неотрицательным целым числом.", "expectedVersion");
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException error) {
            throw invalid("Версия выходит за допустимый диапазон.", "expectedVersion");
        }
    }

    private static PaperEditorException invalid(String message, String field) {
        return new PaperEditorException(INVALID_PAPER_REQUEST, message, field, null);
    }

    private static PaperEditorException missing(String message, String field) {
        return new PaperEditorException(PRECONDITION_REQUIRED, message, field, null);
    }

    @ExceptionHandler(PaperEditorException.class)
    ProblemDetail editorFailure(PaperEditorException error, HttpServletRequest request) {
        HttpStatus status = switch (error.code()) {
            case PRECONDITION_REQUIRED -> HttpStatus.PRECONDITION_REQUIRED;
            case INVALID_PAPER_REQUEST -> HttpStatus.BAD_REQUEST;
            default -> HttpStatus.CONFLICT;
        };
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, error.getMessage());
        problem.setProperty("code", error.code().name());
        problem.setProperty("field", error.field());
        if (error.currentVersion() != null) {
            problem.setProperty("currentVersion", Long.toString(error.currentVersion()));
            problem.setProperty("paperUrl", request.getRequestURI());
        }
        return problem;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail validationFailure(MethodArgumentNotValidException error) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Проверьте поля запроса.");
        var fields = new LinkedHashMap<String, String>();
        error.getBindingResult().getFieldErrors().forEach(field -> fields.putIfAbsent(field.getField(), field.getDefaultMessage()));
        problem.setProperty("code", INVALID_PAPER_REQUEST.name());
        problem.setProperty("fields", fields);
        return problem;
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ProblemDetail malformedRequest() {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Неверный формат запроса или идентификатора.");
        problem.setProperty("code", INVALID_PAPER_REQUEST.name());
        return problem;
    }
}
