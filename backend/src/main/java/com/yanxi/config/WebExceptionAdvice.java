package com.yanxi.config;

import com.yanxi.dto.Result;
import com.yanxi.exception.BizException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 全局异常处理器。
 * <p>
 * 原来这里只有一个 RuntimeException 兜底，会把「座位库存不足」这类业务提示
 * 和系统异常混在一起，前端永远只能看到"服务器异常"，排查要靠翻日志。
 * 这里按异常类型分级处理。
 *
 * @author 李石
 */
@Slf4j
@RestControllerAdvice
public class WebExceptionAdvice {

    /**
     * 业务异常：把提示语原样返回给用户，只记 warn 不打堆栈。
     */
    @ExceptionHandler(BizException.class)
    public Result handleBizException(BizException e) {
        log.warn("业务异常：{}", e.getMessage());
        return Result.fail(e.getMessage());
    }

    /**
     * 参数校验异常（@Valid + @RequestBody）
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public Result handleValidException(MethodArgumentNotValidException e) {
        String msg = formatFieldErrors(e.getBindingResult().getFieldErrors());
        log.warn("参数校验失败：{}", msg);
        return Result.fail(msg);
    }

    /**
     * 参数绑定异常（表单提交、@ModelAttribute）
     */
    @ExceptionHandler(BindException.class)
    public Result handleBindException(BindException e) {
        String msg = formatFieldErrors(e.getBindingResult().getFieldErrors());
        log.warn("参数绑定失败：{}", msg);
        return Result.fail(msg);
    }

    /**
     * 接口不存在（404）：路径没有匹配到任何处理器。
     * 需要配合 spring.mvc.throw-exception-if-no-handler-found=true 才会抛到此。
     */
    @ExceptionHandler(NoHandlerFoundException.class)
    public ResponseEntity<Result> handleNoHandler(NoHandlerFoundException e) {
        log.warn("接口不存在(404)：{}", e.getRequestURL());
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Result.fail("接口不存在，请检查请求路径是否正确（404）"));
    }

    /**
     * 请求方法不支持（405）：路径匹配到了，但用的 HTTP 方法不对（如该用 POST 却发了 DELETE）。
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Result> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        log.warn("请求方法不支持(405)：{} 不被允许，支持的方法={}",
                e.getMethod(), e.getSupportedMethods());
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .body(Result.fail("请求方法不被支持，请检查是否用了正确的 GET/POST 等方法（405）"));
    }

    /**
     * 兜底异常：保留完整堆栈，但对外只暴露统一文案，避免泄露内部信息。
     */
    @ExceptionHandler(Exception.class)
    public Result handleException(Exception e) {
        log.error("服务异常", e);
        return Result.fail("服务器异常，请稍后再试");
    }

    private String formatFieldErrors(List<FieldError> fieldErrors) {
        if (fieldErrors == null || fieldErrors.isEmpty()) {
            return "参数错误";
        }
        return fieldErrors.stream()
                .map(field -> field.getField() + ":" + field.getDefaultMessage())
                .collect(Collectors.joining("，"));
    }
}
