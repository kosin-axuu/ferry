package cn.axuu.example;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 示例宿主应用。
 * <p>
 * 它自己不提供任何业务代码：文件上传、秒传、断点续传、服务端下载这些接口，
 * 全部来自 {@code cn.axuu:kosin-ferry} 这个 starter，通过
 * {@code META-INF/spring/...AutoConfiguration.imports} 自动装配进来。
 * <p>
 * 所以这个类存在的意义就是证明一件事——<b>引依赖 + 配置即可，不用写一行胶水代码</b>。
 * 启动后直接访问：
 * <ul>
 *   <li>{@code GET /api/file/list} 仓库列表</li>
 *   <li>{@code GET /api/file/upload/list} 进行中的上传会话</li>
 *   <li>{@code GET /api/download/list} 下载任务列表</li>
 * </ul>
 *
 * @author kosin
 */
@SpringBootApplication
public class KosinExampleApplication {

    public static void main(String[] args) {
        SpringApplication.run(KosinExampleApplication.class, args);
    }
}