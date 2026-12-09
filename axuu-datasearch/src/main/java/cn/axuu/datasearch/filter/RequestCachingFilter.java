package cn.axuu.datasearch.filter;


import cn.axuu.datasearch.config.wrapper.CachedMultipartHttpServletRequest;
import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;
import org.springframework.web.util.ContentCachingRequestWrapper;

import java.io.IOException;

/**
 * 请求缓存过滤器
 *
 * @author kosin
 */
public class RequestCachingFilter implements Filter {

    /**
     * Spring Framework 7 removed the single-arg constructor of ContentCachingRequestWrapper,
     * the content cache limit (bytes) must now be given explicitly. What gets cached here is
     * the feature-search condition JSON, so 1MB is far more than enough; anything beyond
     * the limit is simply not cached, so the condition body must stay under this size.
     */
    private static final int CONTENT_CACHE_LIMIT = 1024 * 1024;

    @Override
    public void init(FilterConfig filterConfig) throws ServletException {
        Filter.super.init(filterConfig);
    }

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain filterChain)
            throws IOException, ServletException {
        HttpServletRequest httpServletRequest = (HttpServletRequest) servletRequest;
        if (new StandardServletMultipartResolver().isMultipart(httpServletRequest)) {
            CachedMultipartHttpServletRequest cachedRequest = new CachedMultipartHttpServletRequest(httpServletRequest);
            filterChain.doFilter(cachedRequest, servletResponse);
        } else {
            ContentCachingRequestWrapper cachingRequest = new ContentCachingRequestWrapper(httpServletRequest, CONTENT_CACHE_LIMIT);
            filterChain.doFilter(cachingRequest, servletResponse);
        }
    }

    @Override
    public void destroy() {
        Filter.super.destroy();
    }
}
