package cn.axuu.sharding.example;

import cn.axuu.sharding.annotation.EnableShardingMyBatis;
import cn.axuu.sharding.example.mapper.ContractOcrMapper;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;

/**
 * axuu-sharding 演示宿主启动类。
 * <p>
 * 排除 Spring Boot 默认单库 {@code DataSourceAutoConfiguration}，由 {@code axuu-sharding} 按
 * {@code axuu.sharding.*} 装配 2 库 × 10 表（{@code contract_ocr_00..09}）分片数据源。
 */
@SpringBootApplication(exclude = {DataSourceAutoConfiguration.class})
@EnableShardingMyBatis(basePackageClasses = ContractOcrMapper.class)
public class AxuuShardingExampleApplication {

    public static void main(String[] args) {
        SpringApplication.run(AxuuShardingExampleApplication.class, args);
    }
}
