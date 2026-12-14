package cn.axuu.featuresearch.config;

import cn.axuu.featuresearch.exception.InvalidFeatureSearchException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 将高级搜索非法入参异常统一映射为 HTTP 400 JSON 响应。
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
public class FeatureSearchExceptionHandler {

    @ExceptionHandler(InvalidFeatureSearchException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidFeatureSearch(InvalidFeatureSearchException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", "INVALID_FEATURE_SEARCH");
        body.put("message", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }
}
