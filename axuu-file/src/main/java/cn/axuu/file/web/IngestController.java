package cn.axuu.file.web;

import cn.axuu.file.model.FileMeta;
import cn.axuu.file.model.UploadSession;
import cn.axuu.file.service.IngestService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 秒传与分片上传 REST 接口。
 * <p>
 * 典型调用（前端或客户端 SDK）：
 * <ol>
 *   <li>{@code POST /api/file/upload/init} 带 filename / size / digest，
 *       响应里的 {@code instant=true} 就是秒传命中，上传到此结束；</li>
 *   <li>未命中时按响应的 {@code chunkSize} 切片，只传 {@code missingChunks} 里的序号：
 *       {@code POST /api/file/upload/{uploadId}/chunk?index=N}；</li>
 *   <li>{@code POST /api/file/upload/{uploadId}/complete} 合并入库。</li>
 * </ol>
 * 中途失败或换台机器重传，只要内容相同（摘要相同），重新 init 会拿回同一个 uploadId，
 * 已传分片自动复用 —— 这就是上传侧的断点续传。
 *
 * @author kosin
 */
@RestController
@RequestMapping("/api/file")
public class IngestController {

    private final IngestService ingestService;

    public IngestController(IngestService ingestService) {
        this.ingestService = ingestService;
    }

    /**
     * 秒传检查兼上传初始化
     *
     * @param digest    整文件摘要，算法与服务端 axuu.file.ingest.digest-algorithm 一致
     * @param filename  文件名
     * @param size      文件字节数
     * @param chunkSize 期望分片大小，可不传由服务端决定
     * @return 会话。instant=true 表示秒传命中
     */
    @PostMapping("/upload/init")
    public UploadSession init(@RequestParam("digest") String digest,
                              @RequestParam("filename") String filename,
                              @RequestParam("size") long size,
                              @RequestParam(value = "chunkSize", required = false) Long chunkSize) {
        return ingestService.init(digest, filename, size, chunkSize == null ? 0L : chunkSize);
    }

    /**
     * 查询已传分片，断点续传时用来取差集
     *
     * @param uploadId 会话 ID
     * @return 会话
     */
    @GetMapping("/upload/{uploadId}")
    public ResponseEntity<UploadSession> status(@PathVariable("uploadId") String uploadId) {
        try {
            return ResponseEntity.ok(ingestService.status(uploadId));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    /**
     * 上传一个分片
     *
     * @param uploadId 会话 ID
     * @param index    分片序号，从 0 开始
     * @param chunk    分片内容
     * @return 更新后的会话
     * @throws IOException 读取失败
     */
    @PostMapping("/upload/{uploadId}/chunk")
    public ResponseEntity<UploadSession> chunk(@PathVariable("uploadId") String uploadId,
                                               @RequestParam("index") int index,
                                               @RequestPart("chunk") MultipartFile chunk) throws IOException {
        try (InputStream in = chunk.getInputStream()) {
            return ResponseEntity.ok(ingestService.uploadChunk(uploadId, index, in));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
        }
    }

    /**
     * 合并分片入库。服务端会复核全文件摘要，不一致即丢弃
     *
     * @param uploadId 会话 ID
     * @return 文件元数据
     */
    @PostMapping("/upload/{uploadId}/complete")
    public ResponseEntity<?> complete(@PathVariable("uploadId") String uploadId) {
        try {
            return ResponseEntity.ok(ingestService.complete(uploadId));
        } catch (RuntimeException e) {
            return error(e);
        }
    }

    /**
     * 放弃上传并清理已传分片
     *
     * @param uploadId 会话 ID
     * @return 是否确有此会话
     */
    @DeleteMapping("/upload/{uploadId}")
    public Map<String, Object> abort(@PathVariable("uploadId") String uploadId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", ingestService.abort(uploadId));
        return body;
    }

    /**
     * 整文件直传，小文件免去切片流程，同样登记摘要供后续秒传
     *
     * @param file     文件
     * @param filename 文件名，不传用上传原名
     * @return 文件元数据
     * @throws IOException 读取失败
     */
    @PostMapping("/upload/single")
    public ResponseEntity<FileMeta> single(@RequestPart("file") MultipartFile file,
                                           @RequestParam(value = "filename", required = false) String filename)
            throws IOException {
        String name = filename == null || filename.trim().isEmpty() ? file.getOriginalFilename() : filename;
        try (InputStream in = file.getInputStream()) {
            return ResponseEntity.ok(ingestService.store(name, file.getSize(), in));
        }
    }

    /**
     * 把服务器上已有的文件纳入秒传索引，不复制数据
     *
     * @param filePath 服务器本机绝对路径
     * @param filename 展示文件名，不传取路径末段
     * @return 文件元数据
     * @throws IOException 文件不可读
     */
    @PostMapping("/import")
    public ResponseEntity<?> importLocal(@RequestParam("filePath") String filePath,
                                         @RequestParam(value = "filename", required = false) String filename) {
        try {
            return ResponseEntity.ok(ingestService.importLocal(filePath, filename));
        } catch (IOException | IllegalArgumentException e) {
            return error(e);
        }
    }

    /**
     * 摘要查重，客户端上传前可先问一次
     *
     * @param digest 文件摘要
     * @return 命中时返回文件元数据，未命中 404
     */
    @GetMapping("/check")
    public ResponseEntity<FileMeta> check(@RequestParam("digest") String digest) {
        FileMeta meta = ingestService.findByDigest(digest);
        return meta == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(meta);
    }

    /**
     * 仓库内已登记的文件列表
     *
     * @return 元数据集合
     */
    @GetMapping("/list")
    public Collection<FileMeta> files() {
        return ingestService.files();
    }

    /**
     * 进行中的上传会话，运维排查用
     *
     * @return 会话列表
     */
    @GetMapping("/upload/list")
    public Collection<UploadSession> sessions() {
        return ingestService.sessions();
    }

    private ResponseEntity<Map<String, Object>> error(Throwable e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", false);
        body.put("message", e.getMessage());
        return ResponseEntity.badRequest().body(body);
    }
}