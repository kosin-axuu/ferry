package cn.axuu.ferry.config;

import cn.axuu.ferry.client.FerryClient;
import cn.axuu.ferry.factory.DownloadTaskFactory;
import cn.axuu.ferry.factory.LocalDownloadTaskFactory;
import cn.axuu.ferry.factory.WebDownloadTaskFactory;
import cn.axuu.ferry.service.DownloadManager;
import cn.axuu.ferry.service.DownloadTaskListener;
import cn.axuu.ferry.service.FileService;
import cn.axuu.ferry.service.IngestService;
import cn.axuu.ferry.service.abs.DownloadTask;
import cn.axuu.ferry.service.impl.LocalFileService;
import cn.axuu.ferry.web.DownloadController;
import cn.axuu.ferry.web.IngestController;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * ferry 自动装配。引入本依赖后无需任何配置即可注入并使用下载/秒传能力：
 * <ul>
 *   <li>{@link FileService}：文件仓库，默认本地磁盘 + JSON 秒传索引；
 *       需要换成数据库、Redis 或对象存储时注册一个同类型 Bean 覆盖；</li>
 *   <li>{@link DownloadManager}：服务端下载（分片 + 断点续传）；</li>
 *   <li>{@link IngestService}：接收客户端上传（秒传 + 分片续传）；</li>
 *   <li>{@link FerryClient}：本机作为调用方访问远端 ferry 服务，默认关闭，
 *       配 {@code axuu.ferry.client.enabled=true} 才注册；</li>
 *   <li>两个 REST 控制器只在 Servlet Web 环境注册。</li>
 * </ul>
 * 全部 Bean 都是 {@code @ConditionalOnMissingBean}，用户随时可以自己接管。
 * 关掉总开关：{@code axuu.ferry.enabled=false}。
 *
 * @author kosin
 */
@AutoConfiguration
@EnableConfigurationProperties(FerryProperties.class)
@ConditionalOnProperty(prefix = "axuu.ferry", name = "enabled", havingValue = "true", matchIfMissing = true)
@Import({FerryAutoConfiguration.WebControllers.class})
public class FerryAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public FileService fileService(FerryProperties properties, ObjectProvider<ObjectMapper> objectMapper) {
        // 非 Web 环境可能没有 ObjectMapper，LocalFileService 内部会兜一个
        return new LocalFileService(properties, objectMapper.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    public WebDownloadTaskFactory webDownloadTaskFactory(FerryProperties properties, FileService fileService) {
        return new WebDownloadTaskFactory(properties, fileService);
    }

    @Bean
    @ConditionalOnMissingBean
    public LocalDownloadTaskFactory localDownloadTaskFactory(FerryProperties properties, FileService fileService) {
        return new LocalDownloadTaskFactory(properties, fileService);
    }

    /**
     * 收集用户自定义工厂与事件监听器。两者都按 {@code @Order} 排序：
     * 工厂先匹配先生效，所以想接管 ftp:// 之类协议的用户工厂应排在内置工厂之前；
     * 监听器按顺序逐个回调，用来把下载历史落库、发通知或写审计
     */
    @Bean
    @ConditionalOnMissingBean
    public DownloadManager downloadManager(FerryProperties properties, FileService fileService,
                                           ObjectProvider<DownloadTaskFactory<? extends DownloadTask>> factories,
                                           ObjectProvider<DownloadTaskListener> listeners) {
        List<DownloadTaskFactory<? extends DownloadTask>> chain = new ArrayList<>();
        factories.orderedStream().forEach(chain::add);
        if (chain.stream().noneMatch(f -> f instanceof WebDownloadTaskFactory)) {
            chain.add(new WebDownloadTaskFactory(properties, fileService));
        }
        if (chain.stream().noneMatch(f -> f instanceof LocalDownloadTaskFactory)) {
            chain.add(new LocalDownloadTaskFactory(properties, fileService));
        }
        List<DownloadTaskListener> sink = new ArrayList<>();
        listeners.orderedStream().forEach(sink::add);
        return new DownloadManager(chain, properties, sink);
    }

    @Bean
    @ConditionalOnMissingBean
    public IngestService ingestService(FerryProperties properties, FileService fileService) {
        return new IngestService(properties, fileService);
    }

    /**
     * 远端调用端。开关打开却没配 base-url 时直接启动失败：静默跳过会让注入方
     * 以为拿到了 Bean，实际运行时才炸，排查成本更高
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "axuu.ferry.client", name = "enabled", havingValue = "true")
    public FerryClient ferryClient(FerryProperties properties, ObjectProvider<ObjectMapper> objectMapper) {
        if (properties.getClient().getBaseUrl() == null || properties.getClient().getBaseUrl().isBlank()) {
            throw new IllegalStateException("axuu.ferry.client.enabled=true 时必须配置 "
                    + "axuu.ferry.client.base-url");
        }
        return new FerryClient(properties.getClient(), objectMapper.getIfAvailable());
    }

    /**
     * 维护任务：回收断头上传会话、清理残留临时分片。
     * 用独立守护线程而不是 @EnableScheduling，避免给宿主应用带来全局副作用
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public FerryMaintenance ferryMaintenance(FerryProperties properties, IngestService ingestService,
                                                     FileService fileService) {
        return new FerryMaintenance(properties, ingestService, fileService);
    }

    /**
     * Web 层。只有真正跑 Servlet 容器时才注册，纯命令行或 WebFlux 应用不会被拖累
     */
    @AutoConfiguration
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnClass(name = "org.springframework.web.bind.annotation.RestController")
    @ConditionalOnProperty(prefix = "axuu.ferry", name = "enabled", havingValue = "true", matchIfMissing = true)
    protected static class WebControllers {

        @Bean
        @ConditionalOnMissingBean
        @ConditionalOnProperty(prefix = "axuu.ferry.download", name = "enabled", havingValue = "true",
                matchIfMissing = true)
        public DownloadController downloadController(DownloadManager downloadManager, FileService fileService) {
            return new DownloadController(downloadManager, fileService);
        }

        @Bean
        @ConditionalOnMissingBean
        @ConditionalOnProperty(prefix = "axuu.ferry.ingest", name = "enabled", havingValue = "true",
                matchIfMissing = true)
        public IngestController ingestController(IngestService ingestService) {
            return new IngestController(ingestService);
        }
    }

    /**
     * 周期清理器。间隔取会话 TTL 的一半，保证过期会话最多滞留一个周期就被回收
     */
    public static final class FerryMaintenance implements AutoCloseable {

        private final ScheduledExecutorService scheduler;

        FerryMaintenance(FerryProperties properties, IngestService ingestService, FileService fileService) {
            long period = Math.max(60_000L, properties.getIngest().getSessionTtl() / 2);
            this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "ferry-maintenance");
                t.setDaemon(true);
                return t;
            });
            this.scheduler.scheduleWithFixedDelay(() -> {
                try {
                    ingestService.purgeExpired();
                    if (fileService instanceof LocalFileService local) {
                        local.sweepStaleTempParts();
                    }
                } catch (RuntimeException ignored) {
                    // 清理失败不能拖垮调度线程，下个周期再来
                }
            }, period, period, TimeUnit.MILLISECONDS);
        }

        @Override
        public void close() {
            scheduler.shutdownNow();
        }
    }
}