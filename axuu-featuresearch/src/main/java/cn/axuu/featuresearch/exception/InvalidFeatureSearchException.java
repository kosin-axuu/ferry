package cn.axuu.featuresearch.exception;

/**
 * 高级搜索参数非法异常（如 JSON 结构错误、未知操作符、非法列名、超出递归深度或未在白名单中）。
 * <p>
 * 在 Web 层通常映射为 HTTP 400 Bad Request。
 */
public class InvalidFeatureSearchException extends RuntimeException {

    public InvalidFeatureSearchException(String message) {
        super(message);
    }

    public InvalidFeatureSearchException(String message, Throwable cause) {
        super(message, cause);
    }
}
