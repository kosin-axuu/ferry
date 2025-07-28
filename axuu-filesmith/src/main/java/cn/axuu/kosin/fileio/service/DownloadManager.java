package cn.axuu.kosin.fileio.service;

import cn.axuu.kosin.fileio.factory.DownloadTaskFactory;
import cn.axuu.kosin.fileio.service.abs.DownloadTask;
import cn.hutool.core.io.FileUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class DownloadManager<T extends DownloadTask> {

    private final Logger log = LoggerFactory.getLogger(getClass());

    private final ConcurrentHashMap<String, T> tasks = new ConcurrentHashMap<>();

    private final ExecutorService executor = Executors.newCachedThreadPool();

    private final DownloadTaskFactory<T> factory;

    public DownloadManager(DownloadTaskFactory<T> factory) {
        this.factory = factory;
    }

    public void startDownload(String id, String originFilePath, String filename, int threads) {
        try {
            String originFileName = (filename != null && !filename.isEmpty()) ? filename : resolveFileName(originFilePath);
            T task = factory.create(id, originFilePath, originFileName, threads);
            tasks.put(id, task);
            executor.submit(task);
        } catch (Exception e) {
            throw new RuntimeException("创建下载任务失败", e);
        }
    }

    /**
     * 解析文件名
     *
     * @param originFilePath originFilePath
     * @return 文件名称
     */
    public String resolveFileName(String originFilePath) {
        try {
            if (originFilePath == null || originFilePath.isEmpty()) {
                return originFilePath;
            }

            if (originFilePath.startsWith("http")) {
                HttpURLConnection conn = (HttpURLConnection) new URL(originFilePath).openConnection();
                conn.setRequestMethod("HEAD");
                conn.connect();

                String disposition = conn.getHeaderField("Content-Disposition");
                String filename = getFileNameFromContentDisposition(disposition);
                if (filename != null && !filename.isEmpty()) {
                    return filename;
                }
            }
            return FileUtil.getName(originFilePath);
        } catch (IOException e) {
            log.error("解析文件名失败: {}", e.getMessage(), e);
            return "downloaded-file";
        }
    }

    /**
     * 从内容处置得到文件名
     *
     * @param contentDisposition Content-Disposition
     * @return 文件名称
     */
    public String getFileNameFromContentDisposition(String contentDisposition) {
        if (contentDisposition == null) return null;

        String fileName;

        // Try filename*
        Pattern filenameStarPattern = Pattern.compile("filename\\*=(?:UTF-8'')?([^;]+)");
        Matcher matcherStar = filenameStarPattern.matcher(contentDisposition);
        if (matcherStar.find()) {
            fileName = matcherStar.group(1);
            fileName = URLDecoder.decode(fileName, StandardCharsets.UTF_8);
            return fileName;
        }

        // Try filename=
        Pattern filenamePattern = Pattern.compile("filename=\"?([^\";]+)\"?");
        Matcher matcher = filenamePattern.matcher(contentDisposition);
        if (matcher.find()) {
            return matcher.group(1);
        }

        return null;
    }

    /**
     * 根据任务ID获取任务
     *
     * @param id 任务ID
     * @return 下载任务
     */
    public T getTask(String id) {
        return tasks.get(id);
    }

    /**
     * 获取全部任务
     *
     * @return
     */
    public Collection<T> getAllTasks() {
        return tasks.values();
    }

    /**
     * 暂停下载
     *
     * @param id
     */
    public void pauseDownload(String id) {
        T task = tasks.get(id);
        if (task != null) {
            task.pause();
        }
    }

    /**
     * 恢复下载
     *
     * @param id
     */
    public void resumeDownload(String id) {
        T task = tasks.get(id);
        if (task != null) {
            task.resume();
        }
    }

}
