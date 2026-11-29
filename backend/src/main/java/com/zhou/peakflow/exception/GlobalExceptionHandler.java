package com.zhou.peakflow.exception;

import com.zhou.peakflow.enums.ResultCode;
import com.zhou.peakflow.pojo.Result;
import com.zhou.peakflow.utils.IpUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.NoHandlerFoundException;

import javax.servlet.http.HttpServletRequest;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {
    @Value("${spring.profiles.active:dev}")
    private String profile;

    @ExceptionHandler(BusinessException.class)
    public Result<Object> handleBusinessException(BusinessException e, HttpServletRequest request) {
        log.warn("业务异常：code={}, message={}, uri={} {}, ip={}",
                e.getCode(), e.getMessage(),
                request.getMethod(), request.getRequestURI(),
                IpUtil.getClientIp(request));

        if (e.getData() != null) {
            return Result.error(e.getCode(), e.getMessage(), e.getData());
        }
        return Result.error(e.getCode(), e.getMessage());
    }

    @ExceptionHandler({RedisConnectionFailureException.class, RedisSystemException.class})
    public ResponseEntity<Result<Void>> handleRedisUnavailable(Exception e,
                                                               HttpServletRequest request) {
        log.error("Redis 不可用，接口降级：{} {}", request.getMethod(), request.getRequestURI(), e);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Result.error(ResultCode.CACHE_ERROR.getCode(), "缓存服务暂不可用，请稍后重试"));
    }

    @ExceptionHandler(QueryTimeoutException.class)
    public ResponseEntity<Result<Void>> handleQueryTimeout(QueryTimeoutException e,
                                                           HttpServletRequest request) {
        if (e.getCause() instanceof io.lettuce.core.RedisCommandTimeoutException) {
            log.error("Redis 命令超时，接口降级：{} {}", request.getMethod(), request.getRequestURI(), e);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Result.error(ResultCode.CACHE_ERROR.getCode(), "缓存服务暂不可用，请稍后重试"));
        }
        log.error("查询超时：", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Result.error(ResultCode.DB_ERROR));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public Result<Map<String, String>> handleValidationExceptions(MethodArgumentNotValidException e) {
        Map<String, String> errors = collectFieldErrors(e.getBindingResult().getAllErrors());
        log.warn("参数校验失败（JSON 请求体）：errors={}", errors);
        return Result.error(ResultCode.PARAM_VALID_FAIL.getCode(),
                ResultCode.PARAM_VALID_FAIL.getMessage(), errors);
    }

    @ExceptionHandler(BindException.class)
    public Result<Map<String, String>> handleBindException(BindException e) {
        Map<String, String> errors = collectFieldErrors(e.getBindingResult().getAllErrors());
        log.warn("参数绑定失败（表单）：errors={}", errors);
        return Result.error(ResultCode.PARAM_ERROR.getCode(), ResultCode.PARAM_ERROR.getMessage(), errors);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public Result<String> handleMissingParams(MissingServletRequestParameterException e) {
        log.warn("缺少请求参数：paramName={}", e.getParameterName());
        return Result.error(ResultCode.PARAM_MISSING.getCode(),
                String.format("缺少必要参数：%s", e.getParameterName()));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public Result<String> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        String message = String.format("参数%s类型错误，期望类型：%s",
                e.getName(), e.getRequiredType().getSimpleName());
        log.warn("参数类型错误：msg={}", message);
        return Result.error(ResultCode.PARAM_FORMAT_ERROR.getCode(), message);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public Result<String> handleHttpMessageNotReadable(HttpMessageNotReadableException e) {
        log.warn("请求体反序列化失败：msg={}", e.getMessage());
        return Result.error(ResultCode.PARAM_FORMAT_ERROR.getCode(), "请求体格式错误");
    }

    @ExceptionHandler(HttpMessageNotWritableException.class)
    public Result<String> handleHttpMessageNotWritable(HttpMessageNotWritableException e) {
        log.warn("响应序列化失败：msg={}", e.getMessage());
        return Result.error(ResultCode.PARAM_FORMAT_ERROR.getCode(), "响应体格式错误");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public Result<String> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        log.warn("请求方法不支持：method={}", e.getMethod());
        return Result.error(HttpStatus.METHOD_NOT_ALLOWED.value(),
                String.format("不支持的请求方法：%s", e.getMethod()));
    }

    @ExceptionHandler(NoHandlerFoundException.class)
    public Result<String> handleNotFound(NoHandlerFoundException e) {
        log.warn("接口不存在：method={}, url={}", e.getHttpMethod(), e.getRequestURL());
        return Result.error(ResultCode.NOT_FOUND);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public Result<String> handleDataIntegrityViolationException(DataIntegrityViolationException e) {
        log.warn("数据库唯一约束冲突：msg={}", e.getMessage());
        return Result.error(ResultCode.DB_ERROR.getCode(), "操作失败，该数据已存在，请勿重复操作");
    }

    @ExceptionHandler({SQLException.class, DataAccessException.class})
    public Result<String> handleDatabaseException(Exception e) {
        log.error("数据库操作异常：", e);
        return Result.error(ResultCode.DB_ERROR);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public Result<String> handleAccessDeniedException(AccessDeniedException e) {
        log.warn("权限拒绝：msg={}", e.getMessage());
        return Result.error(ResultCode.FORBIDDEN);
    }

    @ExceptionHandler(AuthenticationException.class)
    public Result<String> handleAuthenticationException(AuthenticationException e) {
        log.warn("认证失败：msg={}", e.getMessage());
        return Result.error(ResultCode.UNAUTHORIZED.getCode(), "账号或密码错误");
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public Result<String> handleMissingRequestHeaderException(MissingRequestHeaderException e) {
        String headerName = e.getHeaderName();
        log.warn("缺少请求头：headerName={}", headerName);
        if ("Authorization".equals(headerName)) {
            return Result.error(ResultCode.UNAUTHORIZED, "请先登录");
        }
        return Result.error(ResultCode.PARAM_MISSING, "缺少必要请求头：" + headerName);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public Result<String> handleMaxUploadSizeExceededException(MaxUploadSizeExceededException e) {
        log.warn("上传文件超限：msg={}", e.getMessage());
        return Result.error(ResultCode.PARAM_ERROR.getCode(), "文件大小超过限制，最大支持 2MB");
    }

    @ExceptionHandler(Exception.class)
    public Result<String> handleException(Exception e) {
        log.error("系统异常（兜底）：", e);
        if ("dev".equals(profile) || "test".equals(profile)) {
            return Result.error(ResultCode.SYSTEM_ERROR.getCode(),
                    "系统繁忙，请稍后重试（" + e.getClass().getSimpleName() + "）");
        }
        return Result.error(ResultCode.SYSTEM_ERROR);
    }

    private Map<String, String> collectFieldErrors(java.util.List<org.springframework.validation.ObjectError> allErrors) {
        Map<String, String> errors = new HashMap<>();
        allErrors.forEach(error -> errors.put(((FieldError) error).getField(), error.getDefaultMessage()));
        return errors;
    }
}
