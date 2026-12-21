package cn.axuu.featuresearch.filter;

import cn.axuu.featuresearch.config.wrapper.RepeatableReadHttpServletRequestWrapper;
import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Locale;

/**
 * 多 Content-Type 感知的请求体缓存过滤器。
 * <p>
 * 针对不同请求类型采取差异化缓存策略，避免盲目读取导致 OOM、表单参数丢失或破坏文件上传流：
 * <ul>
 *     <li>{@code GET / HEAD / OPTIONS / TRACE}：无请求体，直接透传（拦截器可从 Query 参数提取 {@code featureSearch}）；</li>
 *     <li>{@code application/json}、{@code application/*+json}、{@code text/json}、{@code text/plain}：
 *         在不超过 {@code maxCacheBytes} 时使用 {@link RepeatableReadHttpServletRequestWrapper} 缓存，支持拦截器与 {@code @RequestBody} 重复读取；</li>
 *     <li>{@code application/x-www-form-urlencoded}：直接透传，由容器原生解析参数映射，防止提前消费流导致 {@code getParameter()} 为空；</li>
 *     <li>{@code multipart/form-data}：直接透传，绝不把上传的二进制文件读入堆内存；DispatcherServlet 解析 multipart 后，
 *         拦截器可直接通过 {@code getParameter("featureSearch")} 读取文本条件，文件流完整留给业务 Controller；</li>
 *     <li>其他二进制/流式类型（{@code application/octet-stream}、{@code image/*}、{@code text/event-stream} 等）或超过大小上限的请求：直接透传不缓存。</li>
 * </ul>
 */
public class RequestCachingFilter implements Filter {

    public static final int DEFAULT_MAX_CACHE_BYTES = 1024 * 1024;
    public static final String DEFAULT_TRIGGER_HEADER = "X-Feature-Search";

    private static final Logger log = LoggerFactory.getLogger(RequestCachingFilter.class);

    private final int maxCacheBytes;
    private final boolean requireTriggerHeader;
    private final String triggerHeaderName;

    public RequestCachingFilter() {
        this(DEFAULT_MAX_CACHE_BYTES, false, DEFAULT_TRIGGER_HEADER);
    }

    public RequestCachingFilter(int maxCacheBytes) {
        this(maxCacheBytes, false, DEFAULT_TRIGGER_HEADER);
    }

    public RequestCachingFilter(int maxCacheBytes, boolean requireTriggerHeader, String triggerHeaderName) {
        this.maxCacheBytes = maxCacheBytes > 0 ? maxCacheBytes : DEFAULT_MAX_CACHE_BYTES;
        this.requireTriggerHeader = requireTriggerHeader;
        this.triggerHeaderName = (triggerHeaderName == null || triggerHeaderName.trim().isEmpty())
                ? DEFAULT_TRIGGER_HEADER
                : triggerHeaderName.trim();
    }

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain filterChain)
            throws IOException, ServletException {
        if (!(servletRequest instanceof HttpServletRequest)) {
            filterChain.doFilter(servletRequest, servletResponse);
            return;
        }
        HttpServletRequest httpRequest = (HttpServletRequest) servletRequest;

        if (httpRequest instanceof RepeatableReadHttpServletRequestWrapper) {
            filterChain.doFilter(httpRequest, servletResponse);
            return;
        }

        if (!shouldCacheBody(httpRequest)) {
            filterChain.doFilter(httpRequest, servletResponse);
            return;
        }

        long contentLength = httpRequest.getContentLengthLong();
        if (contentLength > maxCacheBytes) {
            log.debug("请求体长度 {} 超过缓存上限 {} 字节，跳过高级搜索请求体缓存: {} {}",
                    contentLength, maxCacheBytes, httpRequest.getMethod(), httpRequest.getRequestURI());
            filterChain.doFilter(httpRequest, servletResponse);
            return;
        }

        RepeatableReadHttpServletRequestWrapper wrapped = new RepeatableReadHttpServletRequestWrapper(httpRequest, maxCacheBytes);
        if (!wrapped.isBodyCached()) {
            log.debug("流式请求体超过缓存上限 {} 字节，已无损回退透传: {} {}",
                    maxCacheBytes, httpRequest.getMethod(), httpRequest.getRequestURI());
        }
        filterChain.doFilter(wrapped, servletResponse);
    }

    /**
     * 判断当前请求是否应当缓存请求体流。
     */
    boolean shouldCacheBody(HttpServletRequest request) {
        String method = request.getMethod();
        if (method == null) {
            return false;
        }
        String upperMethod = method.toUpperCase(Locale.ROOT);
        if (!("POST".equals(upperMethod) || "PUT".equals(upperMethod)
                || "PATCH".equals(upperMethod) || "DELETE".equals(upperMethod))) {
            return false;
        }

        // 若开启触发 Header 门控，则仅在前端显式携带触发 Header 时才缓存请求体，避免无关写接口的内存拷贝
        if (requireTriggerHeader) {
            String headerVal = request.getHeader(triggerHeaderName);
            if (headerVal == null || headerVal.trim().isEmpty()
                    || "false".equalsIgnoreCase(headerVal.trim())
                    || "0".equals(headerVal.trim())) {
                return false;
            }
        }

        String contentType = request.getContentType();
        if (contentType == null || contentType.trim().isEmpty()) {
            return false;
        }
        String mediaType = contentType.toLowerCase(Locale.ROOT);
        int semicolon = mediaType.indexOf(';');
        if (semicolon >= 0) {
            mediaType = mediaType.substring(0, semicolon).trim();
        }

        // multipart 与表单参数由容器/Spring 原生处理，不提前消费 InputStream
        if (mediaType.startsWith("multipart/") || "application/x-www-form-urlencoded".equals(mediaType)) {
            return false;
        }

        // 仅对 JSON 及纯文本 JSON 请求体做内存缓存
        return "application/json".equals(mediaType)
                || "text/json".equals(mediaType)
                || "text/plain".equals(mediaType)
                || (mediaType.startsWith("application/") && mediaType.endsWith("+json"));
    }
}
