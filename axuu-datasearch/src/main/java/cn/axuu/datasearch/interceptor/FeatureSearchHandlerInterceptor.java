package cn.axuu.datasearch.interceptor;

import cn.axuu.datasearch.abs.FeatureSearchThreadLocal;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.util.CollectionUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.util.ContentCachingRequestWrapper;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@SuppressWarnings("all")
public class FeatureSearchHandlerInterceptor extends FeatureSearchThreadLocal implements HandlerInterceptor {

    /**
     * Spring Framework 7 removed the single-arg constructor of ContentCachingRequestWrapper,
     * the content cache limit (bytes) must now be given explicitly. What gets cached here is
     * the feature-search condition JSON, so 1MB is far more than enough; anything beyond
     * the limit is simply not cached, so the condition body must stay under this size.
     */
    private static final int CONTENT_CACHE_LIMIT = 1024 * 1024;

    private final Logger log = LoggerFactory.getLogger(getClass());

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /**
     * 拦截处理程序的执行。在HandlerMapping确定适当的处理程序对象之后调用，但在HandlerAdapter调用处理程序之前调用。
     * DispatcherServlet在一个执行链中处理一个处理程序，该执行链由任意数量的拦截器组成，处理程序本身在最后。
     * 有了这个方法，每个拦截器可以决定中止执行链，通常是发送一个HTTP错误或编写一个自定义响应。
     * 注意:对于异步请求处理有特殊的考虑。更多细节请参见AsyncHandlerInterceptor。
     *
     * @param request  current HTTP request
     * @param response current HTTP response
     * @param handler  chosen handler to execute, for type and/or instance evaluation
     * @return
     * @throws Exception
     */
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (HttpMethod.POST.matches(request.getMethod()) && !new StandardServletMultipartResolver().isMultipart(request)) {
            ContentCachingRequestWrapper cachingRequest = new ContentCachingRequestWrapper(request, CONTENT_CACHE_LIMIT);
            request = cachingRequest;
            String body = new String(cachingRequest.getContentAsByteArray(), cachingRequest.getCharacterEncoding());
            if (StringUtils.isNotBlank(body)) {
                Map<String, Object> map = new HashMap<>();
                Map<String, Object> bodyMap = OBJECT_MAPPER.readValue(body, Map.class);
                Object featureSearch = bodyMap.get("featureSearch");
                if (featureSearch instanceof List && (CollectionUtils.isEmpty((Collection<?>) featureSearch))) {
                    featureSearch = null;
                }
                Object tableCode = bodyMap.get("tableCode");
                map.put("featureSearch", featureSearch);
                map.put("tableCode", tableCode);
                String valueAsString = OBJECT_MAPPER.writeValueAsString(map);
                super.setData(valueAsString);
            }
        }
        return HandlerInterceptor.super.preHandle(request, response, handler);
    }

    /**
     * 拦截处理程序的执行。在HandlerAdapter实际调用处理程序之后，但在DispatcherServlet呈现视图之前调用。
     * 可以通过给定的ModelAndView将额外的model对象暴露给view。
     * DispatcherServlet在由任意数量的拦截器组成的执行链中处理处理程序，处理程序本身位于执行链的最后。
     * 有了这个方法，每个拦截器都可以对一个执行进行后处理，按照执行链的逆顺序进行应用。
     * 注意:对于异步请求处理有特殊的考虑。更多细节请参见AsyncHandlerInterceptor。
     *
     * @param request      current HTTP request
     * @param response     current HTTP response
     * @param handler      the handler (or {@link HandlerMethod}) that started asynchronous
     *                     execution, for type and/or instance examination
     * @param modelAndView the {@code ModelAndView} that the handler returned
     *                     (can also be {@code null})
     * @throws Exception
     */
    @Override
    public void postHandle(HttpServletRequest request, HttpServletResponse response, Object handler, ModelAndView modelAndView) throws Exception {
        log.info("FeatureSearchHandlerInterceptor --> postHandle");
        HandlerInterceptor.super.postHandle(request, response, handler, modelAndView);
    }

    /**
     * 请求处理完成后回调，即渲染视图后回调。将在处理程序执行的任何结果上被调用，从而允许适当的资源清理。
     * 注意:只有在拦截器的preHandle方法成功完成并返回true时才会被调用!
     * 与postHandle方法一样，该方法将在链中的每个拦截器上反向调用，因此第一个拦截器将是最后一个被调用的。
     * 注意:对于异步请求处理有特殊的考虑。更多细节请参见AsyncHandlerInterceptor。
     *
     * @param request  current HTTP request
     * @param response current HTTP response
     * @param handler  the handler (or {@link HandlerMethod}) that started asynchronous
     *                 execution, for type and/or instance examination
     * @param ex       any exception thrown on handler execution, if any; this does not
     *                 include exceptions that have been handled through an exception resolver
     * @throws Exception
     */
    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) throws Exception {
        super.clearData();
        log.info("FeatureSearchHandlerInterceptor --> afterCompletion");
        HandlerInterceptor.super.afterCompletion(request, response, handler, ex);
    }
}
