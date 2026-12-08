package cn.axuu.ferry.service;

import cn.axuu.ferry.config.FerryProperties;
import cn.axuu.ferry.model.FileMeta;
import cn.axuu.ferry.model.UploadSession;
import cn.axuu.ferry.support.Digests;
import cn.axuu.ferry.support.FileNames;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 上传 / 秒传服务（服务端侧）。
 * <p>
 * <b>秒传怎么成立</b>：客户端先算整文件摘要并 init，服务端拿摘要查索引。
 * 命中就直接返回已有文件，一个字节都不用传。未命中时按摘要派生<b>稳定</b>的 uploadId，
 * 于是同一份内容无论从哪台机器、断几次发起都落到同一批分片，天然就是断点续传。
 * <p>
 * <b>为什么不信任客户端摘要</b>：合并完成后服务端重新算一遍全文件摘要并与上报值比对，
 * 不一致即判定传错并丢弃，否则错误内容会污染索引，让后续秒传命中错文件。
 * <p>
 * 会话记录只在内存，但分片落在仓库目录，所以进程重启后客户端只要重新 init
 * （仍得到同一 uploadId），已传分片照旧可用。
 *
 * @author kosin
 */
public class IngestService {

    private static final Logger log = LoggerFactory.getLogger(IngestService.class);

    private static final int COPY_BUFFER = 64 * 1024;

    private final FerryProperties properties;
    private final FileService fileService;

    /**
     * uploadId -> 会话记录
     */
    private final Map<String, Record> sessions = new ConcurrentHashMap<>();

    public IngestService(FerryProperties properties, FileService fileService) {
        this.properties = properties;
        this.fileService = fileService;
    }

    /**
     * 初始化上传，即秒传检查。
     *
     * @param digest    客户端算出的整文件摘要
     * @param filename  文件名
     * @param fileSize  声明的文件字节数
     * @param chunkSize 客户端期望的分片大小，小于等于 0 时用服务端默认值
     * @return 会话视图。<code>instant=true</code> 表示秒传命中，无需再传任何分片
     */
    public UploadSession init(String digest, String filename, long fileSize, long chunkSize) {
        String algorithm = fileService.digestAlgorithm();
        String normalized = normalizeDigest(digest);
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("digest 不能为空，秒传需要整文件摘要");
        }
        if (fileSize <= 0) {
            throw new IllegalArgumentException("fileSize 必须大于 0");
        }
        FerryProperties.Ingest ingest = properties.getIngest();
        if (ingest.getMaxFileSize() > 0 && fileSize > ingest.getMaxFileSize()) {
            throw new IllegalArgumentException("文件超过允许大小: " + fileSize + " > " + ingest.getMaxFileSize());
        }
        String safeName = FileNames.sanitize(filename);
        validateExtension(safeName);

        // 先查索引：内容已在仓库里，直接秒传
        Optional<FileMeta> hit = fileService.findByDigest(normalized);
        if (hit.isPresent()) {
            log.info("秒传命中: {} -> {}", safeName, hit.get().getFileId());
            return view(hit.get(), normalized, algorithm, safeName, fileSize, 0L, true);
        }

        long size = chunkSize > 0 ? Math.min(chunkSize, ingest.getDefaultChunkSize())
                : ingest.getDefaultChunkSize();
        int chunks = chunkCount(fileSize, size);
        if (chunks > ingest.getMaxChunkCount()) {
            throw new IllegalArgumentException("分片数过多: " + chunks + " > " + ingest.getMaxChunkCount()
                    + "，请增大 chunkSize");
        }
        String uploadId = stableUploadId(normalized, size);
        Record record = sessions.compute(uploadId, (id, existing) ->
                existing != null && existing.digest.equals(normalized) && existing.chunkSize == size
                        ? existing.touch(safeName)
                        : new Record(id, normalized, algorithm, size, fileSize, safeName));
        UploadSession out = view(null, normalized, algorithm, record.filename, fileSize, size, false);
        out.setUploadId(record.uploadId);
        out.setTotalChunks(chunks);
        applyProgress(out, record);
        log.debug("上传会话就绪: {} 待传 {} 片", uploadId, out.getMissingChunks().size());
        return out;
    }

    /**
     * 查询会话与已传分片，即断点续传时客户端要问的「我还缺哪几片」
     *
     * @param uploadId 会话 ID
     * @return 会话视图
     */
    public UploadSession status(String uploadId) {
        Record record = require(uploadId);
        UploadSession out = view(null, record.digest, record.digestAlgorithm, record.filename,
                record.fileSize, record.chunkSize, false);
        out.setUploadId(record.uploadId);
        out.setTotalChunks(chunkCount(record.fileSize, record.chunkSize));
        if (record.fileId != null) {
            out.setInstant(true);
            out.setFile(fileService.get(record.fileId).orElse(null));
            out.setMissingChunks(new ArrayList<>());
            out.setUploadedChunks(allIndexes(out.getTotalChunks()));
            return out;
        }
        applyProgress(out, record);
        return out;
    }

    /**
     * 接收一个分片。分片走存储层的提交语义，所以断连留下的半截分片不会被当成已传完
     *
     * @param uploadId 会话 ID
     * @param index    分片序号
     * @param in       分片内容
     * @return 更新后的会话视图
     * @throws IOException 写入失败
     */
    public UploadSession uploadChunk(String uploadId, int index, InputStream in) throws IOException {
        Record record = require(uploadId);
        if (record.fileId != null) {
            throw new IllegalStateException("该上传已完成: " + uploadId);
        }
        int total = chunkCount(record.fileSize, record.chunkSize);
        if (index < 0 || index >= total) {
            throw new IllegalArgumentException("分片序号越界: " + index + "，应为 0~" + (total - 1));
        }
        long expect = lastChunkSize(record.fileSize, record.chunkSize, index, total);
        PartSink sink = fileService.beginPart(record.uploadId, index);
        long written;
        try {
            written = pipe(in, sink, expect);
            if (written != expect) {
                throw new IOException("分片 " + index + " 长度不符: " + written + " != " + expect
                        + "，请确认客户端切片大小与服务端返回的 chunkSize 一致");
            }
            sink.commit();
        } catch (IOException | RuntimeException e) {
            sink.abort();
            throw e;
        }
        record.lastActiveAt = System.currentTimeMillis();

        UploadSession out = view(null, record.digest, record.digestAlgorithm, record.filename,
                record.fileSize, record.chunkSize, false);
        out.setUploadId(record.uploadId);
        out.setTotalChunks(total);
        applyProgress(out, record);
        return out;
    }

    /**
     * 分片齐了则合并、复核摘要并入库
     *
     * @param uploadId 会话 ID
     * @return 文件元数据
     * @throws IOException 分片缺失或校验失败
     */
    public FileMeta complete(String uploadId) {
        Record record = require(uploadId);
        if (record.fileId != null) {
            Optional<FileMeta> known = fileService.get(record.fileId);
            if (known.isPresent()) {
                return known.get();
            }
        }
        int total = chunkCount(record.fileSize, record.chunkSize);
        List<Integer> missing = missing(record.uploadId, total, fileService.completedParts(record.uploadId));
        if (!missing.isEmpty()) {
            throw new IllegalStateException("还有 " + missing.size() + " 个分片未上传: "
                    + compact(missing));
        }
        FileMeta meta = new FileMeta();
        meta.setFilename(FileNames.sanitize(record.filename));
        meta.setDigest(record.digest);
        meta.setDigestAlgorithm(record.digestAlgorithm);
        meta.setSize(record.fileSize);
        meta.setContentType(FileNames.probeContentType(record.filename));
        meta.setSource("upload");
        FileMeta published;
        try {
            published = fileService.publishParts(record.uploadId, meta);
        } catch (IOException e) {
            fileService.dropParts(record.uploadId);
            sessions.remove(uploadId);
            throw new IllegalStateException("合并入库失败: " + e.getMessage(), e);
        }
        // 服务端复核：客户端摘要可能算错、传错内容或恶意伪造
        if (published.getDigest() != null && !published.getDigest().equals(record.digest)) {
            fileService.delete(published.getFileId());
            sessions.remove(uploadId);
            throw new IllegalStateException("文件校验失败：服务端算出的摘要与客户端上报不一致，已丢弃。"
                    + "expected=" + record.digest + " actual=" + published.getDigest());
        }
        record.fileId = published.getFileId();
        record.lastActiveAt = System.currentTimeMillis();
        sessions.remove(uploadId);
        fileService.dropParts(uploadId);
        log.info("上传入库完成: {} ({} 字节) fileId={} digest={}", published.getFilename(),
                published.getSize(), published.getFileId(), published.getDigest());
        return published;
    }

    /**
     * 整文件直传，小文件免去 init/分片流程。同样登记摘要供后续秒传
     *
     * @param filename 文件名
     * @param size     声明大小，小于等于 0 时不校验
     * @param in       文件内容
     * @return 文件元数据
     * @throws IOException 写入失败
     */
    public FileMeta store(String filename, long size, InputStream in) throws IOException {
        String safeName = FileNames.sanitize(filename);
        validateExtension(safeName);
        FerryProperties.Ingest ingest = properties.getIngest();
        if (ingest.getMaxFileSize() > 0 && size > ingest.getMaxFileSize()) {
            throw new IllegalArgumentException("文件超过允许大小: " + size);
        }
        String scope = "single" + Long.toHexString(System.nanoTime());
        PartSink sink = fileService.beginPart(scope, 0);
        long written;
        try {
            written = pipe(in, sink, size > 0 ? size : Long.MAX_VALUE);
            if (size > 0 && written != size) {
                throw new IOException("上传长度不符: " + written + " != " + size);
            }
            sink.commit();
        } catch (IOException | RuntimeException e) {
            sink.abort();
            fileService.dropParts(scope);
            throw e;
        }
        FileMeta meta = new FileMeta();
        meta.setFilename(safeName);
        meta.setSize(written);
        meta.setContentType(FileNames.probeContentType(safeName));
        meta.setSource("upload-single");
        FileMeta published = fileService.publishParts(scope, meta);
        fileService.dropParts(scope);
        return published;
    }

    /**
     * 放弃一次上传，删除已上传分片与会话
     *
     * @param uploadId 会话 ID
     * @return 是否确有此会话
     */
    public boolean abort(String uploadId) {
        Record record = uploadId == null ? null : sessions.remove(uploadId);
        fileService.dropParts(uploadId);
        return record != null;
    }

    /**
     * 把服务器上已存在的文件纳入秒传索引，不复制数据，避免大文件白占一倍空间
     *
     * @param filePath 服务器本机绝对路径
     * @param filename 展示文件名，null 时取路径末段
     * @return 文件元数据；内容已存在时返回已有记录
     * @throws IOException 文件不可读或摘要计算失败
     */
    public FileMeta importLocal(String filePath, String filename) throws IOException {
        Path source = Path.of(filePath).toAbsolutePath().normalize();
        if (!Files.isRegularFile(source) || !Files.isReadable(source)) {
            throw new IOException("文件不存在或不可读: " + source);
        }
        FerryProperties.Ingest ingest = properties.getIngest();
        long size = Files.size(source);
        if (ingest.getMaxFileSize() > 0 && size > ingest.getMaxFileSize()) {
            throw new IllegalArgumentException("文件超过允许大小: " + size);
        }
        String name = FileNames.sanitize(filename != null ? filename : source.getFileName().toString());
        validateExtension(name);
        String digest = Digests.hexOf(source, fileService.digestAlgorithm());
        Optional<FileMeta> hit = fileService.findByDigest(digest);
        if (hit.isPresent()) {
            return hit.get();
        }
        FileMeta meta = new FileMeta();
        meta.setFilename(name);
        meta.setDigest(digest);
        meta.setSize(size);
        meta.setContentType(FileNames.probeContentType(name));
        meta.setSource("local");
        meta.setStoragePath(source.toString());
        return fileService.register(meta);
    }

    /**
     * 按摘要查已入库文件，客户端上传前可先问一次，命中即秒传
     *
     * @param digest 文件摘要
     * @return 命中的元数据，未命中返回 null
     */
    public FileMeta findByDigest(String digest) {
        return fileService.findByDigest(digest).orElse(null);
    }

    /**
     * 已登记文件列表
     *
     * @return 元数据集合
     */
    public Collection<FileMeta> files() {
        return fileService.list();
    }

    /**
     * 当前进行中的上传会话，便于运维排查
     *
     * @return 会话视图集合
     */
    public List<UploadSession> sessions() {
        List<UploadSession> out = new ArrayList<>();
        for (Record record : sessions.values()) {
            UploadSession view = view(null, record.digest, record.digestAlgorithm, record.filename,
                    record.fileSize, record.chunkSize, false);
            view.setUploadId(record.uploadId);
            view.setTotalChunks(chunkCount(record.fileSize, record.chunkSize));
            applyProgress(view, record);
            out.add(view);
        }
        return out;
    }

    /**
     * 回收长时间没动静的会话并删掉其分片，防止断头上传把磁盘堆满
     *
     * @return 回收数量
     */
    public int purgeExpired() {
        long deadline = System.currentTimeMillis() - properties.getIngest().getSessionTtl();
        int purged = 0;
        for (Map.Entry<String, Record> entry : sessions.entrySet()) {
            if (entry.getValue().lastActiveAt < deadline) {
                abort(entry.getKey());
                purged++;
            }
        }
        if (purged > 0) {
            log.info("已回收过期上传会话 {} 个", purged);
        }
        return purged;
    }

    private Record require(String uploadId) {
        Record record = uploadId == null ? null : sessions.get(uploadId);
        if (record == null) {
            throw new IllegalArgumentException("上传会话不存在或已结束，请重新 init: " + uploadId);
        }
        if (record.lastActiveAt < System.currentTimeMillis() - properties.getIngest().getSessionTtl()) {
            abort(uploadId);
            throw new IllegalArgumentException("上传会话已超时回收，请重新 init: " + uploadId);
        }
        return record;
    }

    /**
     * 由摘要与分片大小派生会话 ID，因此同一份内容重复 init 必然落回同一批分片
     */
    private String stableUploadId(String digest, long chunkSize) {
        String raw = digest + ':' + chunkSize;
        return Digests.hexOf(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8), "MD5").substring(0, 24);
    }

    private void applyProgress(UploadSession out, Record record) {
        List<Integer> present = new ArrayList<>();
        for (Integer index : fileService.completedParts(record.uploadId)) {
            present.add(index);
        }
        out.setUploadedChunks(present);
        out.setMissingChunks(missing(record.uploadId, out.getTotalChunks(), present));
        if (out.getMissingChunks().isEmpty() && out.getTotalChunks() > 0) {
            record.lastActiveAt = System.currentTimeMillis();
        }
    }

    private List<Integer> missing(String scope, int total, Collection<Integer> present) {
        java.util.Set<Integer> have = new java.util.HashSet<>(present);
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < total; i++) {
            if (!have.contains(i)) {
                out.add(i);
            }
        }
        return out;
    }

    private UploadSession view(FileMeta file, String digest, String algorithm, String filename,
                               long fileSize, long chunkSize, boolean instant) {
        UploadSession out = new UploadSession();
        out.setDigest(digest);
        out.setDigestAlgorithm(algorithm);
        out.setFilename(filename);
        out.setFileSize(fileSize);
        out.setChunkSize(chunkSize);
        out.setInstant(instant);
        out.setFile(file);
        if (file != null) {
            out.setUploadId("done:" + file.getFileId());
            out.setTotalChunks(1);
        }
        return out;
    }

    private static int chunkCount(long fileSize, long chunkSize) {
        long size = Math.max(1L, chunkSize);
        return (int) Math.min(Integer.MAX_VALUE, (fileSize + size - 1) / size);
    }

    private static long lastChunkSize(long fileSize, long chunkSize, int index, int total) {
        if (index < total - 1) {
            return chunkSize;
        }
        long remainder = fileSize % chunkSize;
        return remainder == 0 ? chunkSize : remainder;
    }

    private static List<Integer> allIndexes(int total) {
        List<Integer> out = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            out.add(i);
        }
        return out;
    }

    private static String compact(List<Integer> indexes) {
        StringBuilder sb = new StringBuilder("[");
        int limit = Math.min(indexes.size(), 20);
        for (int i = 0; i < limit; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(indexes.get(i));
        }
        if (indexes.size() > limit) {
            sb.append("...共 ").append(indexes.size()).append(" 个");
        }
        return sb.append(']').toString();
    }

    private String normalizeDigest(String digest) {
        return digest == null ? "" : digest.trim().toLowerCase();
    }

    private void validateExtension(String filename) {
        String[] allowed = properties.getIngest().getAllowedExtensions();
        if (allowed == null || allowed.length == 0) {
            return;
        }
        String ext = FileNames.extension(filename);
        for (String item : allowed) {
            if (item != null && ext.equalsIgnoreCase(item.trim().replaceFirst("^\\.", ""))) {
                return;
            }
        }
        throw new IllegalArgumentException("不允许的文件类型: " + (ext.isEmpty() ? "(无扩展名)" : ext)
                + "，允许: " + String.join(",", allowed));
    }

    private long pipe(InputStream in, PartSink out, long limit) throws IOException {
        byte[] buffer = new byte[COPY_BUFFER];
        long total = 0L;
        int len;
        while (total < limit && (len = in.read(buffer)) != -1) {
            int want = (int) Math.min(len, limit - total);
            out.write(buffer, 0, want);
            total += want;
        }
        return total;
    }

    /**
     * 服务端内部的会话记录。只在内存，重启后由客户端重新 init 复原
     */
    private static final class Record {

        private final String uploadId;
        private final String digest;
        private final String digestAlgorithm;
        private final long chunkSize;
        private final long fileSize;
        private final long createdAt;
        private volatile String filename;
        private volatile long lastActiveAt;
        private volatile String fileId;

        private Record(String uploadId, String digest, String digestAlgorithm, long chunkSize,
                       long fileSize, String filename) {
            this.uploadId = uploadId;
            this.digest = digest;
            this.digestAlgorithm = digestAlgorithm;
            this.chunkSize = chunkSize;
            this.fileSize = fileSize;
            this.filename = filename;
            this.createdAt = System.currentTimeMillis();
            this.lastActiveAt = this.createdAt;
        }

        private Record touch(String filename) {
            this.filename = filename;
            this.lastActiveAt = System.currentTimeMillis();
            return this;
        }
    }
}