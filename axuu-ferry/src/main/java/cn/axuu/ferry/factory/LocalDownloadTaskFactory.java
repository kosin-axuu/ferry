package cn.axuu.ferry.factory;

import cn.axuu.ferry.config.FerryProperties;
import cn.axuu.ferry.service.FileService;
import cn.axuu.ferry.service.LocalDownloadTask;
import cn.axuu.ferry.support.FileNames;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 本机文件复制任务工厂。源是服务器本机的可读普通文件时归它管。
 * <p>
 * 有意排在远程工厂之后：http(s) 已被前一个工厂截走，这里再拒绝 file:// 之类
 * 非本平台路径，并且只承认存在的普通文件，报错比默默失败好。
 *
 * @author kosin
 */
public class LocalDownloadTaskFactory implements DownloadTaskFactory<LocalDownloadTask> {

    private final FerryProperties.Download config;
    private final FileService fileService;

    public LocalDownloadTaskFactory(FerryProperties properties, FileService fileService) {
        this.config = properties.getDownload();
        this.fileService = fileService;
    }

    @Override
    public boolean supports(String originPath) {
        if (originPath == null || originPath.isBlank()) {
            return false;
        }
        String trimmed = originPath.trim();
        String lower = trimmed.toLowerCase();
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("file://")) {
            return false;
        }
        try {
            return Files.isRegularFile(Paths.get(trimmed)) && Files.isReadable(Paths.get(trimmed));
        } catch (java.nio.file.InvalidPathException e) {
            return false;
        }
    }

    @Override
    public LocalDownloadTask create(String id, String originPath, String filename, int threads) {
        return new LocalDownloadTask(id, originPath, filename, threads, config, fileService);
    }

    @Override
    public String resolveFilename(String originPath) {
        Path path = Paths.get(originPath.trim());
        String name = path.getFileName() == null ? null : path.getFileName().toString();
        return name == null ? null : FileNames.sanitize(name);
    }
}