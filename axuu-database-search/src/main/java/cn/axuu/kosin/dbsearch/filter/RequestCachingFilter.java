package cn.axuu.kosin.dbsearch.filter;


import cn.axuu.kosin.dbsearch.config.wrapper.CachedMultipartHttpServletRequest;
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
            ContentCachingRequestWrapper cachingRequest = new ContentCachingRequestWrapper(httpServletRequest);
            filterChain.doFilter(cachingRequest, servletResponse);
        }
    }

    @Override
    public void destroy() {
        Filter.super.destroy();
    }
}
