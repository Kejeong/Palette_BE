package com.backend.global.exception;

import com.backend.global.rsData.RsData;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.List;
import java.util.Map;
import java.util.Objects;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(DomainException.class)
    public ResponseEntity<RsData<Object>> handleDomain(DomainException e, HttpServletRequest req) {
        if (e.statusCode() >= 500) log.error("[{}] {} {}", e.getResultCode(), req.getMethod(), req.getRequestURI(), e);
        else log.info("[{}] {} {}", e.getResultCode(), req.getMethod(), req.getRequestURI());
        return toResponse(e.getResultCode(), e.getMsg(), e.getData());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<RsData<Object>> handleValidation(MethodArgumentNotValidException e) {
        // 입력값(rejectedValue)은 비밀번호 등 민감한 값이 노출될 수 있어 응답에 담지 않음
        List<Map<String, String>> fieldErrors = e.getBindingResult().getFieldErrors().stream()
                .map(f -> Map.of(
                        "field", f.getField(),
                        "reason", Objects.requireNonNullElse(f.getDefaultMessage(), "")))
                .toList();
        return toResponse(GlobalErrorCode.VALIDATION_FAILED, Map.of("fieldErrors", fieldErrors));
    }

    @ExceptionHandler(HandlerMethodValidationException.class)   // @RequestParam·@PathVariable 검증
    public ResponseEntity<RsData<Object>> handleMethodValidation(HandlerMethodValidationException e) {
        return toResponse(GlobalErrorCode.VALIDATION_FAILED, null);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class, HttpMediaTypeNotSupportedException.class})
    public ResponseEntity<RsData<Object>> handleBadRequest(Exception e) {
        return toResponse(GlobalErrorCode.INVALID_REQUEST, null);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)   // spring.servlet.multipart 크기 제한 초과
    public ResponseEntity<RsData<Object>> handleUploadSize(MaxUploadSizeExceededException e) {
        return toResponse(GlobalErrorCode.FILE_TOO_LARGE, null);
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<RsData<Object>> handleMissingHeader(MissingRequestHeaderException e) {
        return toResponse(GlobalErrorCode.HEADER_REQUIRED, Map.of("header", e.getHeaderName()));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<RsData<Object>> handleNoResource(NoResourceFoundException e) {
        return toResponse(GlobalErrorCode.RESOURCE_NOT_FOUND, null);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<RsData<Object>> handleMethodNotAllowed(HttpRequestMethodNotSupportedException e) {
        return toResponse(GlobalErrorCode.METHOD_NOT_ALLOWED, null);
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<RsData<Object>> handleOptimisticLock(Exception e) {
        return toResponse(GlobalErrorCode.CONCURRENT_UPDATE, null);
    }

    // 비관적 잠금 실패 (데드락·잠금 대기 시간 초과). 트랜잭션은 이미 롤백됐으므로 다시 시도하면 된다
    @ExceptionHandler(PessimisticLockingFailureException.class)
    public ResponseEntity<RsData<Object>> handlePessimisticLock(PessimisticLockingFailureException e, HttpServletRequest req) {
        log.warn("PessimisticLockingFailure {} {} {}", req.getMethod(), req.getRequestURI(), e.getMostSpecificCause().getMessage());
        return toResponse(GlobalErrorCode.LOCK_CONFLICT, null);
    }

    // DB 커넥션 풀에서 제한 시간(hikari connection-timeout) 안에 커넥션을 못 받은 경우. 요청이 몰린 것이라 503으로 빨리 돌려준다
    @ExceptionHandler({CannotCreateTransactionException.class, DataAccessResourceFailureException.class})
    public ResponseEntity<RsData<Object>> handleConnectionUnavailable(Exception e, HttpServletRequest req) {
        log.warn("DB connection unavailable {} {}: {}", req.getMethod(), req.getRequestURI(), e.getMessage());
        return toResponse(GlobalErrorCode.SERVICE_BUSY, null);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<RsData<Object>> handleIntegrity(DataIntegrityViolationException e, HttpServletRequest req) {
        // 서비스에서 먼저 중복을 검사하지 못한 경우의 안전망. 원인 SQL은 로그에만 남긴다.
        log.warn("DataIntegrityViolation {} {}", req.getRequestURI(), e.getMostSpecificCause().getMessage());
        return toResponse(GlobalErrorCode.DATA_CONFLICT, null);
    }

    // 클라이언트가 응답을 다 받기 전에 연결을 끊은 경우 (Broken pipe, Connection reset by peer).
    // 예: healthcheck 시간 초과, 사용자가 로딩 중에 창을 닫음. 서버가 고칠 것이 없으므로 운영 로그에 남기지 않는다
    // (DEBUG, 아래 handleUnknown이 잡으면 ERROR·Slack 알림이 된다). Spring 기본 동작과 같다.
    // 받을 상대가 없어 응답 본문도 쓰지 않는다(쓰면 같은 예외가 다시 난다)
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public void handleClientAbort(AsyncRequestNotUsableException e, HttpServletRequest req) {
        log.debug("Client aborted {} {}: {}", req.getMethod(), req.getRequestURI(), e.getMessage());
    }

    // 비동기 요청(SSE 등)이 정한 시간을 넘겨 끝난 경우. 의도된 종료라 ERROR·Slack 알림으로 남기지 않음
    // 응답이 이미 나가는 중일 수 있어 본문은 쓰지 않음
    @ExceptionHandler(AsyncRequestTimeoutException.class)
    public void handleAsyncTimeout(AsyncRequestTimeoutException e, HttpServletRequest req) {
        log.debug("Async request timed out {} {}", req.getMethod(), req.getRequestURI());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<RsData<Object>> handleUnknown(Exception e, HttpServletRequest req) {
        log.error("Unhandled {} {}", req.getMethod(), req.getRequestURI(), e);
        return toResponse(GlobalErrorCode.INTERNAL_ERROR, null);
    }

    private ResponseEntity<RsData<Object>> toResponse(ErrorCode ec, Object data) {
        return toResponse(ec.resultCode(), ec.msg(), data);
    }

    private ResponseEntity<RsData<Object>> toResponse(String resultCode, String msg, Object data) {
        RsData<Object> body = RsData.of(resultCode, msg, data);
        return ResponseEntity.status(body.statusCode()).body(body);
    }
}
