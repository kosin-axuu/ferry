package cn.axuu.kosin.fileio.web;

import cn.axuu.kosin.fileio.service.DownloadManager;
import cn.axuu.kosin.fileio.service.LocalDownloadTask;
import cn.axuu.kosin.fileio.service.WebDownloadTask;
import jakarta.annotation.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.URLConnection;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/download")
public class DownloadController {

    @Resource
    private DownloadManager<WebDownloadTask> webDownloadManager;
    @Resource
    private DownloadManager<LocalDownloadTask> localDownloadManager;

    /**
     * 开始下载
     *
     * @param originFilePath 原始文件地址
     * @param filename       文件名称
     * @param threads        线程数
     * @return ResponseEntity
     */
    @PostMapping("/start")
    public ResponseEntity<Map<String, String>> startDownload(@RequestParam(value = "originFilePath") String originFilePath,
                                                             @RequestParam(value = "filename", required = false) String filename,
                                                             @RequestParam(value = "threads", defaultValue = "4") Integer threads) {
        String id = UUID.randomUUID().toString();
        if (originFilePath.startsWith("http")) {
            webDownloadManager.startDownload(id, originFilePath, filename, threads);
        } else {
            localDownloadManager.startDownload(id, originFilePath, filename, threads);
        }
        return ResponseEntity.ok(Map.of("taskId", id));
    }

    /**
     * 进度条（简单信息）
     *
     * @param id 任务ID
     * @return ResponseEntity
     */
    @GetMapping("/{id}/status")
    public ResponseEntity<Map<String, Object>> getStatus(@PathVariable(value = "id") String id) {
        WebDownloadTask task = webDownloadManager.getTask(id);
        if (task == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        Map<String, Object> result = new HashMap<>();
        result.put("status", task.getStatus()); // downloading, paused, completed
        result.put("progress", task.getProgress()); // 0 ~ 100
        return ResponseEntity.ok(result);
    }

    /**
     * 进度条（完整信息）
     *
     * @param id 任务ID
     * @return ResponseEntity
     */
    @GetMapping("/{id}/progress")
    public ResponseEntity<WebDownloadTask.ProgressInfo> getProgress(@PathVariable(value = "id") String id) {
        WebDownloadTask task = webDownloadManager.getTask(id);
        if (task == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        return ResponseEntity.ok(task.getProgressInfo());
    }

    /**
     * 暂停下载
     *
     * @param id 任务ID
     * @return ResponseEntity
     */
    @PostMapping("/{id}/pause")
    public ResponseEntity<Void> pauseDownload(@PathVariable(value = "id") String id) {
        webDownloadManager.pauseDownload(id);
        return ResponseEntity.ok().build();
    }

    /**
     * 恢复下载
     *
     * @param id 任务ID
     * @return ResponseEntity
     */
    @PostMapping("/{id}/resume")
    public ResponseEntity<Void> resumeDownload(@PathVariable(value = "id") String id) {
        webDownloadManager.resumeDownload(id);
        return ResponseEntity.ok().build();
    }

    /**
     * 取消下载
     *
     * @param id 任务ID
     * @return ResponseEntity
     */
    @PostMapping("/{id}/cancel")
    public ResponseEntity<Void> cancelDownload(@PathVariable(value = "id") String id) {
        WebDownloadTask task = webDownloadManager.getTask(id);
        if (task == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        task.cancel();
        return ResponseEntity.ok().build();
    }

    /**
     * 查看历史
     *
     * @return Collection
     */
    @GetMapping("/history")
    public Collection<WebDownloadTask> getHistory() {
        return webDownloadManager.getAllTasks();
    }

    /**
     * 提供客户端下载接口，支持断点续传
     *
     * @param id          任务ID
     * @param rangeHeader 续传的文件范围: bytes=0-445
     * @return 文件字节数组
     * @throws IOException IOException
     */
    @GetMapping("/{id}/file")
    public ResponseEntity<byte[]> downloadFile(@PathVariable(value = "id") String id,
                                               @RequestHeader(value = "Range", required = false) String rangeHeader) throws IOException {
        WebDownloadTask task = webDownloadManager.getTask(id);
        if (task == null) {
            return ResponseEntity.notFound().build();
        }
        File file = task.getLocalFile();
        if (!file.exists()) {
            return ResponseEntity.notFound().build();
        }

        long fileLength = file.length();
        long start = 0, end = fileLength - 1;

        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            String[] parts = rangeHeader.substring(6).split("-");
            try {
                start = Long.parseLong(parts[0]);
                if (parts.length > 1 && !parts[1].isEmpty()) {
                    end = Long.parseLong(parts[1]);
                }
            } catch (NumberFormatException ignored) {
            }
        }

        if (start > end || start >= fileLength) {
            return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE).build();
        }

        long contentLength = end - start + 1;
        HttpHeaders headers = new HttpHeaders();
        headers.add("Content-Type", URLConnection.guessContentTypeFromName(file.getName()));
        headers.add("Content-Length", Long.toString(contentLength));
        headers.add("Accept-Ranges", "bytes");
        headers.add("Content-Range", "bytes " + start + "-" + end + "/" + fileLength);

        byte[] data;
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            raf.seek(start);
            data = new byte[(int) contentLength];
            raf.readFully(data);
        }

        return ResponseEntity.status(rangeHeader == null ? HttpStatus.OK : HttpStatus.PARTIAL_CONTENT)
                .headers(headers)
                .body(data);
    }

}