package com.ieltspath.notification.api.exception;

import com.ieltspath.events.messaging.InvalidDeadLetterBatchException;
import com.ieltspath.events.messaging.UnknownDeadLetterQueueException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** The client left before the response was written (reload, navigation, abort): there is nobody to answer. */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    void handleClientAbort(HttpServletRequest request) {
        log.debug("Client disconnected before response completed path={}", request.getRequestURI());
    }

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    ResponseEntity<ErrorResponse> notFound(Exception e, HttpServletRequest r) {
        String message = e.getMessage() != null && !e.getMessage().isBlank() ? e.getMessage() : "Không tìm thấy dữ liệu được yêu cầu";
        return error(HttpStatus.NOT_FOUND, message, r, null);
    }

    @ExceptionHandler(com.ieltspath.notification.domain.exception.NotificationNotFoundException.class)
    ResponseEntity<ErrorResponse> notificationNotFound(Exception e, HttpServletRequest r) {
        return error(HttpStatus.NOT_FOUND, e.getMessage(), r, null);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ErrorResponse> responseStatus(ResponseStatusException e, HttpServletRequest r) {
        HttpStatus status = HttpStatus.resolve(e.getStatusCode().value());
        if (status == null) status = HttpStatus.INTERNAL_SERVER_ERROR;
        String message = e.getReason() != null ? e.getReason() : e.getMessage();
        return error(status, message, r, null);
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ErrorResponse> forbidden(Exception e, HttpServletRequest r) {
        return error(HttpStatus.FORBIDDEN, "Bạn không có quyền thực hiện thao tác này", r, null);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorResponse> validation(MethodArgumentNotValidException e, HttpServletRequest r) {
        Map<String, String> d = new LinkedHashMap<>();
        e.getBindingResult().getFieldErrors().forEach(f -> d.put(f.getField(), f.getDefaultMessage()));
        return error(HttpStatus.BAD_REQUEST, "Dữ liệu gửi lên không hợp lệ", r, d);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ErrorResponse> typeMismatch(MethodArgumentTypeMismatchException e, HttpServletRequest r) {
        String name = e.getName() != null && !e.getName().isBlank() ? e.getName() : "parameter";
        return error(HttpStatus.BAD_REQUEST, "Giá trị gửi lên không hợp lệ", r, Map.of("parameter", name));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<ErrorResponse> constraintViolation(ConstraintViolationException e, HttpServletRequest r) {
        return error(HttpStatus.BAD_REQUEST, "Dữ liệu gửi lên không hợp lệ", r, null);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorResponse> unreadableRequest(HttpMessageNotReadableException e, HttpServletRequest r) {
        return error(HttpStatus.BAD_REQUEST, "Nội dung gửi lên không đọc được, vui lòng kiểm tra lại", r, null);
    }

    @ExceptionHandler(org.springframework.web.bind.MissingServletRequestParameterException.class)
    ResponseEntity<ErrorResponse> missingParam(org.springframework.web.bind.MissingServletRequestParameterException e, HttpServletRequest r) {
        return error(HttpStatus.BAD_REQUEST, "Thiếu thông tin bắt buộc trong yêu cầu", r, Map.of("parameter", e.getParameterName()));
    }

    @ExceptionHandler(org.springframework.web.HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ErrorResponse> unsupportedMediaType(org.springframework.web.HttpMediaTypeNotSupportedException e, HttpServletRequest r) {
        return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, e.getMessage(), r, null);
    }

    @ExceptionHandler(org.springframework.web.HttpMediaTypeNotAcceptableException.class)
    ResponseEntity<ErrorResponse> notAcceptable(org.springframework.web.HttpMediaTypeNotAcceptableException e, HttpServletRequest r) {
        return error(HttpStatus.NOT_ACCEPTABLE, e.getMessage(), r, null);
    }

    @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ErrorResponse> methodNotAllowed(org.springframework.web.HttpRequestMethodNotSupportedException e, HttpServletRequest r) {
        return error(HttpStatus.METHOD_NOT_ALLOWED, e.getMessage(), r, null);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ErrorResponse> badRequest(IllegalArgumentException e, HttpServletRequest r) {
        return error(HttpStatus.BAD_REQUEST, e.getMessage(), r, null);
    }

    @ExceptionHandler(UnknownDeadLetterQueueException.class)
    ResponseEntity<ErrorResponse> unknownDeadLetterQueue(UnknownDeadLetterQueueException e, HttpServletRequest r) {
        return error(HttpStatus.NOT_FOUND, e.getMessage(), r, java.util.Map.of("code", "UNKNOWN_DEAD_LETTER_QUEUE"));
    }

    @ExceptionHandler(com.ieltspath.events.messaging.DeadLetterReplayStoppedException.class)
    ResponseEntity<ErrorResponse> replayStopped(com.ieltspath.events.messaging.DeadLetterReplayStoppedException e, HttpServletRequest r) {
        org.slf4j.LoggerFactory.getLogger(GlobalExceptionHandler.class).error("Dead-letter replay stopped part way", e);
        java.util.Map<String, String> details = new java.util.LinkedHashMap<>();
        details.put("code", "DEAD_LETTER_REPLAY_STOPPED");
        details.put("moved", String.valueOf(e.moved()));
        if (e.remaining() != null) {
            details.put("remaining", String.valueOf(e.remaining()));
        }
        return error(HttpStatus.SERVICE_UNAVAILABLE,
                "Chạy lại bị dừng giữa chừng: đã gửi lại " + e.moved() + " tin. Hãy kiểm tra RabbitMQ rồi chạy lại phần còn lại.",
                r, details);
    }

    @ExceptionHandler(InvalidDeadLetterBatchException.class)
    ResponseEntity<ErrorResponse> invalidDeadLetterBatch(InvalidDeadLetterBatchException e, HttpServletRequest r) {
        return error(HttpStatus.BAD_REQUEST, e.getMessage(), r, java.util.Map.of("code", "INVALID_DEAD_LETTER_BATCH"));
    }
    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorResponse> unexpected(Exception e, HttpServletRequest r) {
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "Hệ thống gặp lỗi, vui lòng thử lại sau", r, null);
    }

    private ResponseEntity<ErrorResponse> error(
            HttpStatus status,
            String message,
            HttpServletRequest request,
            Map<String, String> details
    ) {
        // Safety net required for every service: a message without Vietnamese letters is replaced by the generic
        // Vietnamese sentence for its status, and the original is logged for developers.
        String userFacing = com.ieltspath.commonsecurity.error.VietnameseErrorMessages.userFacing(status.value(), message);
        if (!userFacing.equals(message)) {
            log.info("Replaced a non-Vietnamese error message status={} path={} original={}",
                    status.value(), request.getRequestURI(), message);
        }
        ErrorResponse response = new ErrorResponse(
                LocalDateTime.now(),
                status.value(),
                status.getReasonPhrase(),
                userFacing,
                request.getRequestURI(),
                details
        );
        return ResponseEntity.status(status).body(response);
    }
}

