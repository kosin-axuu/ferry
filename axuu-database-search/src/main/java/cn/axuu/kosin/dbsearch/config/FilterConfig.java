package cn.axuu.kosin.dbsearch.config;

import cn.axuu.kosin.dbsearch.filter.RequestCachingFilter;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.servlet.Filter;

/**
 * 过滤器配置
 *
 * @author kosin
 */
@Configuration
public class FilterConfig {

    @Bean
    public FilterRegistrationBean<Filter> someFilterRegistration() {
        FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>();
        registration.setFilter(repeatableFilter());
        registration.addUrlPatterns("/**");
        registration.setName("repeatableFilter");
        registration.setOrder(1);
        return registration;
    }

    @Bean
    public Filter repeatableFilter() {
        return new RequestCachingFilter();
    }

}
