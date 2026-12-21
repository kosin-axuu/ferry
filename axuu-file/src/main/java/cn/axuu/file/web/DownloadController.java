package cn.axuu.file.web;

import cn.axuu.file.model.FileMeta;
import cn.axuu.file.service.DownloadManager;
import cn.axuu.file.service.FileService;
import cn.axuu.file.service.abs.DownloadTask;
import cn.axuu.file.support.RangeResponses;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 下载 REST 接口：提交任务、查询进度、暂停/恢复/取消、取回文件。
 * <p>
 * 路由规则由 {@link DownloadManager} 内部完成：http/https 走远程分片下载，
 * 服务器本机路径走分段复制，调用方只管传地址。
 * <p>
 * 断点续传用法：<b>自己指定 taskId</b> 并在本地记下它。应用重启后用同一个 taskId
 * 再调一次 start，已下完的分片会被跳过，只补剩下的部分。
 *
 * @author kosin
 */
@RestController
@RequestMapping("/api/download")
public class DownloadController {

    private final DownloadManager downloadManager;

    private final FileService fileService;

    public DownloadController(DownloadManager downloadManager, FileService fileService) {
        this.downloadManager = downloadManager;
        this.fileService = fileService;
    }

    /**
     * 开始（或续传）下载
     *
     * @param originFilePath 源地址
     * @param filename       目标文件名，不传则由服务端推断
     * @param threads        分片线程数，不传用配置默认值
     * @param taskId         任务 ID。传入已有 ID 即从断点继续
     * @return taskId 与文件名
     */
    @PostMapping("/start")
    public ResponseEntity<Map<String, Object>> start(@RequestParam("originFilePath") String originFilePath,
                                                    @RequestParam(value = "filename", required = false) String filename,
                                                    @RequestParam(value = "threads", required = false) Integer threads,
                                                    @RequestParam(value = "taskId", required = false) String taskId) {
        String id = (taskId == null || taskId.trim().isEmpty())
                ? downloadManager.start(originFilePath, filename, orZero(threads))
                : doResume(originFilePath, filename, threads, taskId);
        DownloadTask task = downloadManager.getTask(id);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("taskId", id);
        body.put("filename", task == null ? null : task.getFilename());
        body.put("status", task == null ? "unknown" : task.getStatus());
        return ResponseEntity.ok(body);
    }

    private String doResume(String originFilePath, String filename, Integer threads, String taskId) {
        DownloadTask existing = downloadManager.getTask(taskId);
        if (existing != null && !existing.isFinished()) {
            throw new IllegalStateException("任务已在进行中: " + taskId + " (" + existing.getStatus() + ")");
        }
        if (existing != null) {
            // 同 ID 已结束（完成/取消/失败），复用已有记录重新推进即可，无需重建任务
            downloadManager.resume(taskId);
            return taskId;
        }
        downloadManager.start(taskId, originFilePath, filename, orZero(threads));
        return taskId;
    }

    /**
     * 完整进度：状态、百分比、已下/总字节、速度、预估剩余、已完成分片
     *
     * @param id 任务 ID
     * @return 进度快照
     */
    @GetMapping("/{id}/progress")
    public ResponseEntity<DownloadTask.ProgressInfo> progress(@PathVariable("id") String id) {
        DownloadTask task = downloadManager.getTask(id);
        if (task == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(task.getProgressInfo());
    }

    /**
     * 精简状态，适合前端轮询
     *
     * @param id 任务 ID
     * @return status 与 progress
     */
    @GetMapping("/{id}/status")
    public ResponseEntity<Map<String, Object>> status(@PathVariable("id") String id) {
        DownloadTask task = downloadManager.getTask(id);
        if (task == null) {
            return ResponseEntity.notFound().build();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", task.getStatus());
        body.put("progress", task.getProgress());
        body.put("resumable", task.resumable());
        if (task.getErrorMessage() != null) {
            body.put("error", task.getErrorMessage());
        }
        return ResponseEntity.ok(body);
    }

    /**
     * 暂停下载。已完成的分片保留在磁盘上
     *
     * @param id 任务 ID
     * @return 是否成功
     */
    @PostMapping("/{id}/pause")
    public ResponseEntity<Map<String, Object>> pause(@PathVariable("id") String id) {
        return action(downloadManager.pause(id), "已暂停");
    }

    /**
     * 恢复或重试，从已完成分片之后继续
     *
     * @param id 任务 ID
     * @return 是否成功
     */
    @PostMapping("/{id}/resume")
    public ResponseEntity<Map<String, Object>> resume(@PathVariable("id") String id) {
        return action(downloadManager.resume(id), "已恢复");
    }

    /**
     * 取消并删除已下载内容
     *
     * @param id 任务 ID
     * @return 是否成功
     */
    @PostMapping("/{id}/cancel")
    public ResponseEntity<Map<String, Object>> cancel(@PathVariable("id") String id) {
        return action(downloadManager.cancel(id), "已取消");
    }

    /**
     * 从任务表移除记录（不删仓库里的文件）
     *
     * @param id 任务 ID
     * @return 是否成功
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, Object>> remove(@PathVariable("id") String id) {
        return action(downloadManager.remove(id), "已移除");
    }

    /**
     * 任务列表，按提交先后排列
     *
     * @param status 可选，按状态过滤，如 running / paused / completed
     * @return 进度快照列表
     */
    @GetMapping("/list")
    public Collection<DownloadTask.ProgressInfo> list(@RequestParam(value = "status", required = false) String status) {
        List<DownloadTask.ProgressInfo> out = new ArrayList<>();
        for (DownloadTask task : downloadManager.getTasks()) {
            if (status == null || status.trim().isEmpty() || task.getStatus().equalsIgnoreCase(status)) {
                out.add(task.getProgressInfo());
            }
        }
        return out;
    }

    /**
     * 取回下载结果，支持 Range 断点续传与边下边播。
     * <p>
     * 任务完成后可直接按 taskId 取；已入库的文件也可按 fileId 取（见 {@code /file/{fileId}}）
     *
     * @param id    任务 ID
     * @param range Range 请求头，形如 {@code bytes=0-445}
     * @param inline true 浏览器内预览，false 另存为
     * @return 文件内容
     * @throws IOException 读取失败
     */
    @GetMapping("/{id}/file")
    public ResponseEntity<Resource> file(@PathVariable("id") String id,
                                         @RequestHeader(value = "Range", required = false) String range,
                                         @RequestParam(value = "inline", defaultValue = "false") boolean inline)
            throws IOException {
        DownloadTask task = downloadManager.getTask(id);
        if (task == null) {
            return ResponseEntity.notFound().build();
        }
        FileMeta meta = task.getPublished();
        if (meta != null) {
            return serve(absolute(meta.getStoragePath()), range, meta.getFilename(), meta.getContentType(), inline);
        }
        // 还没下完：此时给客户端一个残缺文件比报错更糟，所以直接 409 并说明进度
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .header("X-Download-Progress", Integer.toString(task.getProgress()))
                .build();
    }

    /**
     * 按文件 ID 取回仓库里的任意文件，支持 Range
     *
     * @param fileId 文件 ID
     * @param range  Range 请求头
     * @param inline 是否预览
     * @return 文件内容
     * @throws IOException 读取失败
     */
    @GetMapping("/file/{fileId}")
    public ResponseEntity<Resource> byFileId(@PathVariable("fileId") String fileId,
                                             @RequestHeader(value = "Range", required = false) String range,
                                             @RequestParam(value = "inline", defaultValue = "false") boolean inline)
            throws IOException {
        return fileService.get(fileId)
                .map(meta -> {
                    try {
                        return serve(absolute(meta.getStoragePath()), range, meta.getFilename(),
                                meta.getContentType(), inline);
                    } catch (IOException e) {
                        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).<Resource>build();
                    }
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private static Path absolute(String storagePath) {
        return Paths.get(storagePath).toAbsolutePath().normalize();
    }

    private ResponseEntity<Resource> serve(Path path, String range, String filename, String contentType,
                                          boolean inline) throws IOException {
        if (!Files.isRegularFile(path)) {
            return ResponseEntity.notFound().build();
        }
        return RangeResponses.of(path, range, filename, contentType, inline);
    }

    private ResponseEntity<Map<String, Object>> action(boolean ok, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", ok);
        body.put("message", ok ? message : "任务不存在或状态不允许该操作");
        return ok ? ResponseEntity.ok(body) : ResponseEntity.status(HttpStatus.NOT_FOUND).body(body);
    }

    private int orZero(Integer value) {
        return value == null ? 0 : value;
    }
}