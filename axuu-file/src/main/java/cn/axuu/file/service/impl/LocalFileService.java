package cn.axuu.file.service.impl;

import cn.axuu.file.config.FileProperties;
import cn.axuu.file.model.FileMeta;
import cn.axuu.file.service.FileService;
import cn.axuu.file.service.PartSink;
import cn.axuu.file.support.Digests;
import cn.axuu.file.support.FileNames;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 本地磁盘版文件仓库。
 * <p>
 * 目录结构：
 * <pre>
 * {base-dir}/
 * ├── index/registry.json      秒传索引（内存映射的持久化，重启自动恢复）
 * ├── files/{fileId}-{name}    正式文件
 * └── parts/{scope}/           分片暂存（下载任务 ID 或上传会话 ID 各占一个目录）
 * </pre>
 * 分片先写 {@code N.part.tmp}，{@link PartSink#commit()} 时原子改名成 {@code N.part}，
 * {@link PartSink#abort()} 时删除临时文件。因此磁盘上「存在 N.part」严格等价于
 * 「第 N 片已完整」，断点续传只需列目录，不需要任何额外记账。
 * <p>
 * 索引只在内存读写，落盘异步防抖，批量入库不会被文件 IO 拖慢。
 *
 * @author kosin
 */
public class LocalFileService implements FileService {

    private static final Logger log = LoggerFactory.getLogger(LocalFileService.class);

    private static final String REGISTRY_FILE = "registry.json";
    private static final String PART_SUFFIX = ".part";
    private static final String TMP_SUFFIX = ".part.tmp";
    private static final int COPY_BUFFER = 64 * 1024;
    /**
     * 索引落盘防抖间隔（秒）
     */
    private static final long FLUSH_DELAY_SECONDS = 2;

    private final ObjectMapper objectMapper;
    private final String digestAlgorithm;

    private final Path baseDir;
    private final Path filesDir;
    private final Path partsDir;
    private final Path registryPath;

    /**
     * digest -&gt; 元数据。同一份内容只有一条记录，这就是秒传的全部依据
     */
    private final Map<String, FileMeta> registry = new ConcurrentHashMap<>();

    private final ScheduledExecutorService flusher;

    public LocalFileService(FileProperties properties, ObjectMapper objectMapper) {
        // 没有 MVC 环境时（纯后台任务）容器里可能没有 ObjectMapper，兜一个
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.digestAlgorithm = Digests.normalizeAlgorithm(properties.getIngest().getDigestAlgorithm());
        this.baseDir = Paths.get(properties.getIngest().getBaseDir()).toAbsolutePath().normalize();
        this.filesDir = this.baseDir.resolve("files");
        this.partsDir = this.baseDir.resolve("parts");
        this.registryPath = this.baseDir.resolve("index").resolve(REGISTRY_FILE);
        prepareDirectories();
        loadRegistry();
        this.flusher = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "file-registry-flush");
            t.setDaemon(true);
            return t;
        });
    }

    @Override
    public String digestAlgorithm() {
        return digestAlgorithm;
    }

    @Override
    public PartSink beginPart(String scope, int index) throws IOException {
        if (index < 0) {
            throw new IOException("分片序号非法: " + index);
        }
        Path dir = ensurePartDir(scope);
        Path tmp = dir.resolve(index + TMP_SUFFIX);
        Path committed = dir.resolve(index + PART_SUFFIX);
        Files.deleteIfExists(tmp);
        return new DiskPart(Files.newOutputStream(tmp, StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE), tmp, committed);
    }

    @Override
    public Collection<Integer> completedParts(String scope) {
        List<Integer> indexes = new ArrayList<>();
        Path dir = partDir(scope);
        if (!Files.isDirectory(dir)) {
            return indexes;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path p : stream) {
                String name = p.getFileName().toString();
                if (!name.endsWith(PART_SUFFIX) || !Files.isRegularFile(p)) {
                    continue;
                }
                String digits = name.substring(0, name.length() - PART_SUFFIX.length());
                if (isDigits(digits)) {
                    try {
                        indexes.add(Integer.parseInt(digits));
                    } catch (NumberFormatException ignored) {
                        // 序号溢出，忽略
                    }
                }
            }
        } catch (IOException e) {
            log.warn("读取分片目录失败: {}", dir, e);
        }
        indexes.sort(Comparator.naturalOrder());
        return indexes;
    }

    @Override
    public long partBytes(String scope, int index) {
        if (index < 0) {
            return -1L;
        }
        Path part = partDir(scope).resolve(index + PART_SUFFIX);
        try {
            return Files.isRegularFile(part) ? Files.size(part) : -1L;
        } catch (IOException e) {
            return -1L;
        }
    }

    @Override
    public void dropParts(String scope) {
        try {
            deleteRecursively(partDir(scope));
        } catch (IllegalArgumentException e) {
            log.warn("清理分片目录被拒绝: {}", scope);
        }
    }

    @Override
    public FileMeta publishParts(String scope, FileMeta meta) throws IOException {
        Path dir = partDir(scope);
        Collection<Integer> parts = completedParts(scope);
        if (parts.isEmpty()) {
            throw new IOException("没有任何分片可合并: " + scope);
        }
        int max = -1;
        for (Integer i : parts) {
            max = Math.max(max, i);
        }
        Path merged = dir.resolve("merged");
        long total = 0L;
        byte[] buffer = new byte[COPY_BUFFER];
        try (OutputStream out = Files.newOutputStream(merged, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            for (int i = 0; i <= max; i++) {
                Path part = dir.resolve(i + PART_SUFFIX);
                if (!Files.isRegularFile(part)) {
                    throw new IOException("缺少分片 " + i + "（共需 " + (max + 1) + " 片），拒绝合并");
                }
                try (InputStream in = Files.newInputStream(part)) {
                    int len;
                    while ((len = in.read(buffer)) != -1) {
                        out.write(buffer, 0, len);
                        total += len;
                    }
                }
            }
            out.flush();
        } catch (IOException e) {
            Files.deleteIfExists(merged);
            throw e;
        }
        try {
            meta.setSize(total);
            return publish(merged, meta);
        } finally {
            Files.deleteIfExists(merged);
            deleteRecursively(dir);
        }
    }

    @Override
    public FileMeta publish(Path source, FileMeta meta) throws IOException {
        if (!Files.isRegularFile(source)) {
            throw new IOException("待入库文件不存在: " + source);
        }
        String digest = Digests.hexOf(source, digestAlgorithm);
        // 内容去重：仓库里已有同样内容就复用，新数据直接丢弃，不重复占盘
        Optional<FileMeta> existing = findByDigest(digest);
        if (existing.isPresent()) {
            Files.deleteIfExists(source);
            FileMeta hit = existing.get();
            hit.setFilename(FileNames.sanitize(meta.getFilename()));
            hit.setUpdatedAt(System.currentTimeMillis());
            scheduleFlush();
            return hit;
        }
        if (meta.getFileId() == null || meta.getFileId().trim().isEmpty()) {
            meta.setFileId(newFileId());
        }
        Files.createDirectories(filesDir);
        Path target = filesDir.resolve(meta.getFileId() + "-" + FileNames.sanitize(meta.getFilename()));
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | UnsupportedOperationException e) {
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
            Files.deleteIfExists(source);
        }
        meta.setStoragePath(target.toString());
        meta.setDigest(digest);
        meta.setDigestAlgorithm(digestAlgorithm);
        meta.setSize(Files.size(target));
        if (meta.getContentType() == null || meta.getContentType().trim().isEmpty()) {
            meta.setContentType(FileNames.probeContentType(target));
        }
        long now = System.currentTimeMillis();
        if (meta.getCreatedAt() <= 0) {
            meta.setCreatedAt(now);
        }
        meta.setUpdatedAt(now);
        registry.put(digest, meta);
        scheduleFlush();
        return meta;
    }

    @Override
    public FileMeta register(FileMeta meta) throws IOException {
        Path path = resolve(meta);
        if (!Files.isRegularFile(path)) {
            throw new IOException("文件不存在，无法登记: " + path);
        }
        if (meta.getFileId() == null || meta.getFileId().trim().isEmpty()) {
            meta.setFileId(newFileId());
        }
        String digest = meta.getDigest() == null || meta.getDigest().trim().isEmpty()
                ? Digests.hexOf(path, digestAlgorithm)
                : meta.getDigest().trim().toLowerCase();
        meta.setDigest(digest);
        meta.setDigestAlgorithm(digestAlgorithm);
        if (meta.getSize() <= 0) {
            meta.setSize(Files.size(path));
        }
        if (meta.getContentType() == null || meta.getContentType().trim().isEmpty()) {
            meta.setContentType(FileNames.probeContentType(path));
        }
        long now = System.currentTimeMillis();
        if (meta.getCreatedAt() <= 0) {
            meta.setCreatedAt(now);
        }
        meta.setUpdatedAt(now);
        // 已有同内容记录时不覆盖，避免两份索引指向不同路径
        if (registry.containsKey(digest)) {
            return registry.get(digest);
        }
        registry.put(digest, meta);
        scheduleFlush();
        return meta;
    }

    @Override
    public Optional<FileMeta> findByDigest(String digest) {
        if (digest == null || digest.trim().isEmpty()) {
            return Optional.empty();
        }
        FileMeta meta = registry.get(digest.trim().toLowerCase());
        if (meta == null) {
            return Optional.empty();
        }
        // 文件可能已被手工删除，命中前确认数据还在，否则秒传会指向空文件
        if (!Files.isRegularFile(resolve(meta))) {
            registry.remove(meta.getDigest());
            scheduleFlush();
            return Optional.empty();
        }
        return Optional.of(meta);
    }

    @Override
    public Optional<FileMeta> get(String fileId) {
        if (fileId == null || fileId.trim().isEmpty()) {
            return Optional.empty();
        }
        for (FileMeta meta : registry.values()) {
            if (fileId.equals(meta.getFileId())) {
                return Optional.of(meta);
            }
        }
        return Optional.empty();
    }

    @Override
    public Collection<FileMeta> list() {
        List<FileMeta> all = new ArrayList<>(registry.values());
        all.sort(Comparator.comparingLong(FileMeta::getCreatedAt).reversed());
        return all;
    }

    @Override
    public boolean delete(String fileId) {
        Optional<FileMeta> found = get(fileId);
        if (!found.isPresent()) {
            return false;
        }
        FileMeta meta = found.get();
        boolean gone;
        try {
            gone = Files.deleteIfExists(resolve(meta));
        } catch (IOException e) {
            log.warn("删除文件失败: {}", meta.getStoragePath(), e);
            gone = false;
        }
        if (meta.getDigest() != null) {
            registry.remove(meta.getDigest());
        }
        scheduleFlush();
        return gone;
    }

    /**
     * 立即把索引刷回磁盘。容器停止时由自动装配调用
     */
    public void shutdown() {
        flusher.shutdown();
        try {
            if (!flusher.awaitTermination(3, TimeUnit.SECONDS)) {
                flusher.shutdownNow();
            }
        } catch (InterruptedException e) {
            flusher.shutdownNow();
            Thread.currentThread().interrupt();
        }
        flush();
    }

    /**
     * 清理进程被强杀时可能残留的 {@code .part.tmp}。由定时任务调用
     */
    public void sweepStaleTempParts() {
        if (!Files.isDirectory(partsDir)) {
            return;
        }
        try (Stream<Path> dirs = Files.list(partsDir)) {
            for (Path dir : dirs.collect(Collectors.toList())) {
                if (!Files.isDirectory(dir)) {
                    continue;
                }
                try (Stream<Path> files = Files.list(dir)) {
                    for (Path file : files.collect(Collectors.toList())) {
                        if (Files.isRegularFile(file) && file.getFileName().toString().endsWith(TMP_SUFFIX)) {
                            Files.deleteIfExists(file);
                        }
                    }
                }
            }
        } catch (IOException e) {
            log.debug("清理残留临时分片失败", e);
        }
    }

    /**
     * 仓库根目录，供健康检查与文档展示
     *
     * @return 根目录
     */
    public Path getBaseDir() {
        return baseDir;
    }

    private Path partDir(String scope) {
        return partsDir.resolve(safeSegment(scope));
    }

    private Path ensurePartDir(String scope) throws IOException {
        Path dir = partDir(scope);
        Files.createDirectories(dir);
        return dir;
    }

    private void deleteRecursively(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).collect(Collectors.toList())) {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    log.debug("删除失败: {}", p, e);
                }
            }
        } catch (IOException e) {
            log.warn("删除目录失败: {}", dir, e);
        }
    }

    private void prepareDirectories() {
        try {
            Files.createDirectories(filesDir);
            Files.createDirectories(partsDir);
            Files.createDirectories(registryPath.getParent());
        } catch (IOException e) {
            throw new IllegalStateException("无法创建文件仓库目录: " + baseDir, e);
        }
    }

    private void loadRegistry() {
        if (!Files.isRegularFile(registryPath)) {
            return;
        }
        try {
            List<FileMeta> stored = objectMapper.readValue(registryPath.toFile(),
                    new TypeReference<List<FileMeta>>() {
                    });
            int restored = 0;
            for (FileMeta meta : stored) {
                if (meta == null || meta.getDigest() == null || meta.getStoragePath() == null) {
                    continue;
                }
                if (!Files.isRegularFile(resolve(meta))) {
                    log.debug("索引里的文件已不存在，跳过登记: {}", meta.getStoragePath());
                    continue;
                }
                registry.put(meta.getDigest().toLowerCase(), meta);
                restored++;
            }
            log.info("文件仓库索引已加载: {} 条, 根目录 {}", restored, baseDir);
        } catch (IOException e) {
            log.error("文件仓库索引读取失败，将以空索引启动: {}", registryPath, e);
        }
    }

    private void scheduleFlush() {
        if (flusher.isShutdown()) {
            return;
        }
        try {
            flusher.schedule(this::flush, FLUSH_DELAY_SECONDS, TimeUnit.SECONDS);
        } catch (IllegalStateException ignored) {
            // 容器正在关闭，最后一次落盘由 shutdown() 保证
        }
    }

    private synchronized void flush() {
        try {
            Files.createDirectories(registryPath.getParent());
            Path tmp = registryPath.resolveSibling(REGISTRY_FILE + ".tmp");
            try (OutputStream out = Files.newOutputStream(tmp, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                objectMapper.writeValue(out, new ArrayList<>(registry.values()));
            }
            Files.move(tmp, registryPath, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            log.error("文件仓库索引写入失败: {}", registryPath, e);
        }
    }

    private String newFileId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * 任务 ID / 会话 ID 消毒，杜绝拿拼接路径当参数越权读写仓库目录
     */
    private String safeSegment(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IllegalArgumentException("id 不能为空");
        }
        String cleaned = raw.replaceAll("[^A-Za-z0-9_-]", "");
        if (cleaned.length() > 64) {
            cleaned = cleaned.substring(0, 64);
        }
        if (cleaned.isEmpty()) {
            throw new IllegalArgumentException("非法 id: " + raw);
        }
        return cleaned;
    }

    private static boolean isDigits(String value) {
        if (value.isEmpty()) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * 磁盘分片写入端：写临时文件，commit 时原子改名，abort 时删除。
     * 两者都保证幂等，重复调用不会二次提交
     */
    private static final class DiskPart implements PartSink {

        private final OutputStream out;
        private final Path tmp;
        private final Path committed;
        private final AtomicLong written = new AtomicLong();
        private volatile boolean settled;

        private DiskPart(OutputStream out, Path tmp, Path committed) {
            this.out = out;
            this.tmp = tmp;
            this.committed = committed;
        }

        @Override
        public void write(byte[] buffer, int off, int len) throws IOException {
            if (settled) {
                throw new IOException("分片已结束，不能再写入: " + tmp.getFileName());
            }
            out.write(buffer, off, len);
            written.addAndGet(len);
        }

        @Override
        public long commit() throws IOException {
            if (settled) {
                return written.get();
            }
            settled = true;
            try {
                out.flush();
                out.close();
                Files.move(tmp, committed, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                Files.deleteIfExists(tmp);
                throw e;
            }
            return written.get();
        }

        @Override
        public void abort() {
            settled = true;
            try {
                out.close();
            } catch (IOException ignored) {
                // 关闭失败交给下面的删除兜底
            }
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // 残留的 .tmp 会被下次同名分片覆盖，或被定时清理扫掉
            }
        }

        @Override
        public long written() {
            return written.get();
        }
    }
}
