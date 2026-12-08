package cn.axuu.example;

import cn.axuu.ferry.client.FerryClient;
import cn.axuu.ferry.service.DownloadManager;
import cn.axuu.ferry.service.IngestService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 这个用例不是"形式上的 contextLoads"：它真的把 starter 的三个核心 bean 注入进来。
 * <p>
 * 只要自动装配、配置绑定、bean 依赖关系有任何一处断了（比如 axuu.ferry.* 前缀写错、
 * imports 文件里的类名不对、某个 @ConditionalOnProperty 判断反了），应用就起不来，
 * 这个测试立刻红。它和 axuu-ferry-web 能不能连通是同一件事的两面。
 */
@SpringBootTest
class KosinExampleApplicationTests {

    @Autowired
    private IngestService ingestService;

    @Autowired
    private DownloadManager downloadManager;

    @Autowired
    private FerryClient ferryClient;

    @Test
    void contextLoadsAndStarterIsWired() {
        assertNotNull(ingestService);
        assertNotNull(downloadManager);
        assertNotNull(ferryClient);
    }
}