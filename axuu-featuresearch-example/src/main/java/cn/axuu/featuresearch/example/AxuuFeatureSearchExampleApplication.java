package cn.axuu.featuresearch.example;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * {@code axuu-featuresearch-example} 示例宿主应用启动类。
 * <p>
 * 只需扫描业务自身的 Mapper 包；{@code axuu-featuresearch} 的请求缓存过滤器、MVC 拦截器、
 * MyBatis 高级搜索拦截器与三张元数据表管理 API 全部通过自动装配零侵入生效。
 */
@SpringBootApplication
@MapperScan("cn.axuu.featuresearch.example.mapper")
public class AxuuFeatureSearchExampleApplication {

    public static void main(String[] args) {
        SpringApplication.run(AxuuFeatureSearchExampleApplication.class, args);
    }
}
