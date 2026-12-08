package cn.axuu.ferry.factory;

import cn.axuu.ferry.config.FerryProperties;
import cn.axuu.ferry.service.FileService;
import cn.axuu.ferry.service.WebDownloadTask;

/**
 * 远程下载任务工厂。地址以 http/https 开头时归它管。
 *
 * @author kosin
 */
public class WebDownloadTaskFactory implements DownloadTaskFactory<WebDownloadTask> {

    private final FerryProperties.Download config;
    private final FileService fileService;

    public WebDownloadTaskFactory(FerryProperties properties, FileService fileService) {
        this.config = properties.getDownload();
        this.fileService = fileService;
    }

    @Override
    public boolean supports(String originPath) {
        if (originPath == null || originPath.isBlank()) {
            return false;
        }
        String lower = originPath.trim().toLowerCase();
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    @Override
    public WebDownloadTask create(String id, String originPath, String filename, int threads) {
        return new WebDownloadTask(id, originPath, filename, threads, config, fileService);
    }

    @Override
    public String resolveFilename(String originPath) {
        return WebDownloadTask.detectFilename(originPath, config);
    }
}