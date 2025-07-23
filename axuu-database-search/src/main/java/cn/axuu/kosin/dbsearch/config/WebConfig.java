package cn.axuu.kosin.dbsearch.config;

import cn.axuu.kosin.dbsearch.interceptor.FeatureSearchHandlerInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@EnableWebMvc
public class WebConfig implements WebMvcConfigurer {

    /**
     * 添加Spring MVC生命周期拦截器，用于控制器方法调用和资源处理程序请求的预处理和后处理。
     * 可以注册拦截器来应用于所有请求，或者将其限制在URL模式的一个子集。
     *
     * @param registry
     */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new FeatureSearchHandlerInterceptor())
                .addPathPatterns("/**");
    }

}
